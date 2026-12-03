package ru.tsu.unixlab4;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class JobFiles {

    private final Path inputDirectory;
    private final Path outputDirectory;
    private final Path errorDirectory;

    JobFiles(@Value("${lab.storage-dir}") String directory) throws IOException {
        var root = Path.of(directory);
        inputDirectory = Files.createDirectories(root.resolve("input"));
        outputDirectory = Files.createDirectories(root.resolve("output"));
        errorDirectory = Files.createDirectories(root.resolve("errors"));
    }

    Path input(UUID jobId) {
        return inputDirectory.resolve(jobId + ".wav");
    }

    Path output(UUID jobId) {
        return outputDirectory.resolve(jobId + ".flac");
    }

    Path error(UUID jobId) {
        return errorDirectory.resolve(jobId + ".txt");
    }

    void saveInput(UUID jobId, InputStream wav) throws IOException {
        var temporaryWav = Files.createTempFile(inputDirectory, jobId + "-", ".tmp");
        try {
            Files.copy(wav, temporaryWav, StandardCopyOption.REPLACE_EXISTING);
            publish(temporaryWav, input(jobId));
        } finally {
            Files.deleteIfExists(temporaryWav);
        }
    }

    Path createTemporaryFlac(UUID jobId) throws IOException {
        return Files.createTempFile(outputDirectory, jobId + "-", ".flac.tmp");
    }

    void saveError(UUID jobId, String message) throws IOException {
        var temporaryError = Files.createTempFile(errorDirectory, jobId + "-", ".tmp");
        try {
            Files.writeString(temporaryError, message);
            publish(temporaryError, error(jobId));
        } finally {
            Files.deleteIfExists(temporaryError);
        }
    }

    void publish(Path temporaryFile, Path destination) throws IOException {
        Files.move(temporaryFile, destination,
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
