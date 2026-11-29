package com.lexvay.academic;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Reads an export from a folder under {@code lexvay.academic.drop-root}. Nothing outside the root is reachable: paths are
 * relative and normalized ({@link ExportPaths}), no symbolic link is followed on the way from the root to a file, and a file
 * with a second name (a hard link) is not read, so a link an institution (or anyone with write access to the folder) leaves
 * behind cannot lead out of it. The server runs on Linux or macOS, where the link count is known.
 */
@Component
class DropFolderConnector implements ExportConnector {

    private final AcademicProperties properties;

    DropFolderConnector(AcademicProperties properties) {
        this.properties = properties;
    }

    @Override
    public AcademicSourceKind kind() {
        return AcademicSourceKind.DROP_FOLDER;
    }

    @Override
    public ExportSession open(AcademicSource source) {
        if (!properties.hasDropRoot()) {
            throw new ExportRejected("No drop root is configured on this server (LEXVAY_ACADEMIC_DROP_ROOT)");
        }
        Path root;
        try {
            root = Path.of(properties.dropRoot()).toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("The drop root cannot be read", e);
        }
        Path directory = below(root, ExportPaths.segments(source.connection().dropPath()), true);
        return new Session(directory);
    }

    /**
     * {@code base} followed by {@code segments}, each looked at without following links. Every segment but the last, and the
     * last when {@code lastIsDirectory}, must be a directory; otherwise the last must be a regular file.
     */
    private static Path below(Path base, List<String> segments, boolean lastIsDirectory) {
        Path path = base;
        for (int i = 0; i < segments.size(); i++) {
            path = path.resolve(segments.get(i));
            BasicFileAttributes attributes;
            try {
                attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException e) {
                throw new ExportRejected("The path " + ExportPaths.printable(String.join("/", segments)) + " does not exist");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (attributes.isSymbolicLink()) {
                throw new ExportRejected("The path " + ExportPaths.printable(String.join("/", segments))
                        + " goes through a symbolic link, which is not followed");
            }
            boolean last = i == segments.size() - 1;
            if (last && !lastIsDirectory ? !attributes.isRegularFile() : !attributes.isDirectory()) {
                throw new ExportRejected("The path " + ExportPaths.printable(String.join("/", segments))
                        + (last && !lastIsDirectory ? " is not a regular file" : " is not a directory"));
            }
            if (last && !lastIsDirectory && linkCount(path) > 1) {
                throw new ExportRejected("The file " + ExportPaths.printable(String.join("/", segments))
                        + " has more than one name on the server (a hard link), which is not read");
            }
        }
        return path;
    }

    /**
     * How many names the file has. A hard link to a file outside the root looks like a regular file inside it and is not
     * a symbolic link, so only its link count shows it; an export file has one name (SEC-4).
     */
    private static int linkCount(Path file) {
        try {
            return (Integer) Files.getAttribute(file, "unix:nlink", LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Session implements ExportSession {

        private final Path directory;

        Session(Path directory) {
            this.directory = directory;
        }

        @Override
        public byte[] read(String relativePath, long maxBytes) {
            Path file = below(directory, ExportPaths.segments(relativePath), false);
            try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = in.readNBytes(Math.toIntExact(maxBytes + 1));
                if (bytes.length > maxBytes) {
                    throw new ExportRejected("The file " + ExportPaths.printable(relativePath) + " is larger than " + maxBytes + " bytes");
                }
                return bytes;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
        }
    }
}
