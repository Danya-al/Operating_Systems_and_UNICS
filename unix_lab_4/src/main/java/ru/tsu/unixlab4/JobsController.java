package ru.tsu.unixlab4;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Profile("api")
@RestController
@RequestMapping("/jobs")
class JobsController {

    private static final int WAV_HEADER_SIZE = 12;

    private final JobFiles files;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final int partitionCount;
    private final AtomicInteger nextPartition = new AtomicInteger();

    JobsController(JobFiles files, KafkaTemplate<String, String> kafka,
                   @Value("${lab.topic}") String topic,
                   @Value("${lab.partitions}") int partitionCount) {
        this.files = files;
        this.kafka = kafka;
        this.topic = topic;
        this.partitionCount = partitionCount;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<JobResponse> submit(@RequestParam("file") MultipartFile file) throws IOException {
        var jobId = UUID.randomUUID();
        try (var input = new BufferedInputStream(file.getInputStream())) {
            input.mark(WAV_HEADER_SIZE);
            var header = new String(input.readNBytes(WAV_HEADER_SIZE), StandardCharsets.US_ASCII);
            if (header.length() != WAV_HEADER_SIZE || !header.startsWith("RIFF") || !header.endsWith("WAVE")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a RIFF/WAVE file");
            }
            input.reset();
            files.saveInput(jobId, input);
        }

        var downloadUrl = downloadUrl(jobId);
        int partition = nextPartition.getAndUpdate(value -> (value + 1) % partitionCount);
        try {
            kafka.send(topic, partition, jobId.toString(), jobId.toString()).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return publishUnconfirmed(jobId, downloadUrl);
        } catch (ExecutionException | TimeoutException | KafkaException
                 | org.apache.kafka.common.KafkaException exception) {
            return publishUnconfirmed(jobId, downloadUrl);
        }

        return ResponseEntity.accepted()
                .location(URI.create(downloadUrl))
                .body(new JobResponse(jobId, "accepted", downloadUrl));
    }

    @GetMapping("/{id}/file")
    ResponseEntity<?> download(@PathVariable UUID id) throws IOException {
        var output = files.output(id);
        if (Files.isRegularFile(output)) {
            var disposition = ContentDisposition.attachment().filename(id + ".flac").build();
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("audio/flac"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                    .body(new FileSystemResource(output));
        }

        var error = files.error(id);
        if (Files.isRegularFile(error)) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                    .body(new Failure(id, "failed", Files.readString(error)));
        }

        if (Files.isRegularFile(files.input(id))) {
            return ResponseEntity.accepted().header(HttpHeaders.RETRY_AFTER, "1")
                    .body(new JobResponse(id, "pending", downloadUrl(id)));
        }

        return ResponseEntity.notFound().build();
    }

    private static String downloadUrl(UUID jobId) {
        return "/jobs/" + jobId + "/file";
    }

    private static ResponseEntity<JobResponse> publishUnconfirmed(UUID jobId, String downloadUrl) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new JobResponse(jobId, "publish_unconfirmed", downloadUrl));
    }

    record JobResponse(UUID jobId, String status, String downloadUrl) {}

    record Failure(UUID jobId, String status, String message) {}
}
