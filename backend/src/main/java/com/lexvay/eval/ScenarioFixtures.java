package com.lexvay.eval;

import com.lexvay.document.DocumentService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The synthetic files a key's scenarios add to the program (SEC-11, D-831): read from the key's {@code fixtures} folder, and only when
 * a file is the one the key's source bundle declares by SHA-256, so a fixture that was edited after the labels were written is
 * refused, never scored. A file is named, never a path.
 */
record ScenarioFixtures(Path folder, List<AnswerKey.BundleDocument> declared) {

    byte[] read(String file) {
        if (!Path.of(file).getFileName().toString().equals(file)) {
            throw new IllegalStateException("A fixture is named by its file name, not a path: " + file);
        }
        String expected = declared.stream().filter(d -> d.file().equals(file)).map(AnswerKey.BundleDocument::sha256).findFirst()
                .orElseThrow(() -> new IllegalStateException("The fixture " + file + " is not declared in the source bundle of the key"));
        if (folder == null) {
            throw new IllegalStateException("BLOCKED: the key has no fixtures folder, so the fixture " + file + " cannot be read");
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(folder.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the fixture " + file + " in " + folder, e);
        }
        if (!DocumentService.sha256(bytes).equals(expected)) {
            throw new IllegalStateException("BLOCKED: the fixture " + file + " differs from the file the key declares (SHA-256 " + expected + ")");
        }
        return bytes;
    }
}
