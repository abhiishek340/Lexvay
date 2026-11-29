package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A drop folder reaches nothing outside its root and follows no link (D-598). */
class DropFolderConnectorTest {

    @TempDir Path temp;
    Path root;
    Path outside;
    DropFolderConnector connector;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("drop")).toRealPath();
        outside = Files.createDirectory(temp.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "Fictional secret outside the drop root");
        connector = new DropFolderConnector(new AcademicProperties(root.toString(), Duration.ofSeconds(5), DataSize.ofMegabytes(1)));
    }

    private static AcademicSource source(String dropPath) {
        return new AcademicSource(UUID.randomUUID(), "Fictional", AcademicSourceKind.DROP_FOLDER, null, 60, true,
                new AcademicSource.Connection(dropPath, null, null, null, null, null, null), new AcademicSource.Health(null, null, null, 0, AcademicSourceHealth.NOT_SYNCED),
                null, null, null);
    }

    private Path folder(String name) throws IOException {
        Path folder = Files.createDirectories(root.resolve(name));
        Files.writeString(folder.resolve("manifest.json"), "{}");
        return folder;
    }

    @Test
    void aFileOfTheExportIsRead() throws IOException {
        Path folder = folder("northfield");
        Files.createDirectories(folder.resolve("docs"));
        Files.writeString(folder.resolve("docs/a.txt"), "Fictional text", StandardCharsets.UTF_8);

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThat(session.read("docs/a.txt", 1000)).asString().isEqualTo("Fictional text");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"../outside/secret.txt", "docs/../../outside/secret.txt", "/etc/passwd", "docs//a.txt", "./docs/a.txt",
            "docs\\a.txt", "C:/Windows/win.ini", "", " ", "docs/a\u0000.txt", "docs/a\n.txt"})
    void aPathThatLeavesTheExportIsRefused(String path) throws IOException {
        folder("northfield");

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read(path, 1000)).isInstanceOf(ExportRejected.class);
        }
    }

    /** SEC-4: marks that reorder the text around them, and the second range of control characters, can make a name read as another. */
    @ParameterizedTest
    @ValueSource(strings = {"docs/a\u0085.txt", "docs/a\u009f.txt", "docs/a\u061c.txt", "docs/a\u200e.txt", "docs/a\u200f.txt",
            "docs/a\u202a.txt", "docs/a\u202e.txt", "docs/a\u2066.txt", "docs/a\u2069.txt"})
    void aNameThatHidesWhatItIsIsNotARelativePath(String path) throws IOException {
        folder("northfield");

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read(path, 1000)).isInstanceOf(ExportRejected.class).hasMessageContaining("not a relative path");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"../outside", "..", "/tmp", "a/../../outside", "a\\b"})
    void aSourceCannotPointOutsideTheDropRoot(String dropPath) {
        assertThatThrownBy(() -> connector.open(source(dropPath))).isInstanceOf(ExportRejected.class);
    }

    @Test
    void aLinkToAFileOutsideTheRootIsNotFollowed() throws IOException {
        Path folder = folder("northfield");
        Files.createSymbolicLink(folder.resolve("link.txt"), outside.resolve("secret.txt"));

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read("link.txt", 1000)).isInstanceOf(ExportRejected.class).hasMessageContaining("symbolic link");
        }
    }

    @Test
    void aLinkToADirectoryOnTheWayIsNotFollowed() throws IOException {
        Path folder = folder("northfield");
        Files.createSymbolicLink(folder.resolve("docs"), outside);

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read("docs/secret.txt", 1000)).isInstanceOf(ExportRejected.class).hasMessageContaining("symbolic link");
        }
    }

    /** SEC-4: a hard link is no symbolic link and no check of the path shows it; only the number of names the file has does. */
    @Test
    void aHardLinkToAFileOutsideTheRootIsNotRead() throws IOException {
        Path folder = folder("northfield");
        Files.createLink(folder.resolve("hard.txt"), outside.resolve("secret.txt"));

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read("hard.txt", 1000)).isInstanceOf(ExportRejected.class).hasMessageContaining("hard link");
        }
    }

    @Test
    void aFileThatWasLinkedTwiceInsideTheRootIsNotReadEither() throws IOException {
        Path folder = folder("northfield");
        Files.writeString(folder.resolve("a.txt"), "Fictional text");
        Files.createLink(folder.resolve("b.txt"), folder.resolve("a.txt"));

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read("a.txt", 1000)).isInstanceOf(ExportRejected.class).hasMessageContaining("hard link");
        }
    }

    @Test
    void aSourceFolderThatIsALinkIsNotFollowed() throws IOException {
        Files.createSymbolicLink(root.resolve("linked"), outside);

        assertThatThrownBy(() -> connector.open(source("linked"))).isInstanceOf(ExportRejected.class).hasMessageContaining("symbolic link");
    }

    @Test
    void aMissingFileADirectoryAndAnOversizedFileAreRefused() throws IOException {
        Path folder = folder("northfield");
        Files.createDirectories(folder.resolve("docs"));
        Files.writeString(folder.resolve("big.txt"), "x".repeat(11));

        try (ExportSession session = connector.open(source("northfield"))) {
            assertThatThrownBy(() -> session.read("missing.txt", 100)).isInstanceOf(ExportRejected.class).hasMessageContaining("does not exist");
            assertThatThrownBy(() -> session.read("docs", 100)).isInstanceOf(ExportRejected.class).hasMessageContaining("not a regular file");
            assertThatThrownBy(() -> session.read("big.txt", 10)).isInstanceOf(ExportRejected.class).hasMessageContaining("larger than 10 bytes");
            assertThat(session.read("big.txt", 11)).hasSize(11);
        }
    }

    @Test
    void withoutADropRootNothingIsRead() {
        var unconfigured = new DropFolderConnector(new AcademicProperties("", Duration.ofSeconds(5), DataSize.ofMegabytes(1)));

        assertThatThrownBy(() -> unconfigured.open(source("northfield"))).isInstanceOf(ExportRejected.class).hasMessageContaining("drop root");
    }

    @Test
    void theKindIsDropFolder() {
        assertThat(connector.kind()).isEqualTo(AcademicSourceKind.DROP_FOLDER);
    }
}
