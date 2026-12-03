package ru.tsu.unixlab4;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Profile("worker")
@Component
class FlacWorker {

    private static final Logger LOG = LoggerFactory.getLogger(FlacWorker.class);
    private static final String WORKER_NAME = System.getenv().getOrDefault("HOSTNAME", "local-worker");

    private final JobFiles files;

    FlacWorker(JobFiles files) {
        this.files = files;
    }

    @KafkaListener(topics = "${lab.topic}")
    void convert(ConsumerRecord<String, String> task) throws IOException, InterruptedException {
        var jobId = UUID.fromString(task.value());
        int partition = task.partition();
        var output = files.output(jobId);
        if (Files.isRegularFile(output) || Files.isRegularFile(files.error(jobId))) {
            logStatus(jobId, partition, "already_processed");
            return;
        }

        var input = files.input(jobId);
        if (!Files.isRegularFile(input)) {
            files.saveError(jobId, "The input WAV file is missing.");
            logStatus(jobId, partition, "failed");
            return;
        }

        var temporaryFlac = files.createTemporaryFlac(jobId);
        try {
            var flac = new ProcessBuilder("flac", "--silent", "--force",
                    "-o", temporaryFlac.toString(), input.toString())
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .start();
            try {
                if (!flac.waitFor(60, TimeUnit.SECONDS)) {
                    files.saveError(jobId, "FLAC encoding timed out.");
                    logStatus(jobId, partition, "failed");
                } else if (flac.exitValue() != 0) {
                    files.saveError(jobId, "FLAC could not encode this WAV file.");
                    logStatus(jobId, partition, "failed");
                } else {
                    files.publish(temporaryFlac, output);
                    logStatus(jobId, partition, "done");
                }
            } finally {
                if (flac.isAlive()) {
                    flac.destroyForcibly().waitFor();
                }
            }
        } finally {
            Files.deleteIfExists(temporaryFlac);
        }
    }

    private void logStatus(UUID jobId, int partition, String status) {
        LOG.info("jobId={} partition={} worker={} status={}", jobId, partition, WORKER_NAME, status);
    }
}
