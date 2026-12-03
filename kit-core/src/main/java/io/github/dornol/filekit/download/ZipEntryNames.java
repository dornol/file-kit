package io.github.dornol.filekit.download;

import io.github.dornol.filekit.validator.FilenameValidator;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Validates ZIP entry names and makes them unique within one archive.
 */
final class ZipEntryNames {

    private ZipEntryNames() {
    }

    /**
     * Checks that {@code name} is a relative path of safe segments separated
     * by {@code /}: no leading or trailing slash, no empty, {@code .} or
     * {@code ..} segments, no backslashes or control characters, so that
     * extracting the ZIP cannot write outside the target directory.
     *
     * @throws IllegalArgumentException if the name is unsafe
     */
    static String requireSafe(String name) {
        if (name.isEmpty() || name.startsWith("/") || name.endsWith("/")) {
            throw new IllegalArgumentException("Unsafe ZIP entry name: " + name);
        }
        for (String segment : name.split("/", -1)) {
            if (!FilenameValidator.isSafe(segment)) {
                throw new IllegalArgumentException("Unsafe ZIP entry name: " + name);
            }
        }
        return name;
    }

    /**
     * Hands out unique entry names, comparing case-insensitively because
     * Windows and macOS file systems do: a second {@code photo.jpg} (or
     * {@code PHOTO.JPG}) becomes {@code photo (1).jpg}.
     */
    static final class Registry {

        private final Set<String> files = new HashSet<>();
        private final Set<String> directories = new HashSet<>();

        /** Reserves a name so that no entry is given it. */
        void reserve(String name) {
            files.add(fold(name));
        }

        /**
         * Returns {@code name}, or {@code name} with a {@code " (n)"} suffix
         * before its extension if the name is taken, and registers it.
         *
         * @throws IllegalArgumentException if a parent directory of the name is
         *                                  already a file entry
         */
        String claim(String name) {
            int slash = name.lastIndexOf('/');
            String parent = slash < 0 ? "" : name.substring(0, slash + 1);
            for (int i = parent.indexOf('/'); i >= 0; i = parent.indexOf('/', i + 1)) {
                String dir = fold(parent.substring(0, i));
                if (files.contains(dir)) {
                    throw new IllegalArgumentException(
                            "ZIP entry " + name + " needs directory " + parent.substring(0, i)
                                    + ", which is already a file entry");
                }
            }
            String fileName = name.substring(slash + 1);
            String candidate = name;
            for (int n = 1; isTaken(candidate); n++) {
                candidate = parent + withSuffix(fileName, n);
            }
            files.add(fold(candidate));
            for (int i = parent.indexOf('/'); i >= 0; i = parent.indexOf('/', i + 1)) {
                directories.add(fold(parent.substring(0, i)));
            }
            return candidate;
        }

        private boolean isTaken(String name) {
            String folded = fold(name);
            return files.contains(folded) || directories.contains(folded);
        }

        private static String withSuffix(String fileName, int n) {
            int dot = fileName.lastIndexOf('.');
            if (dot <= 0) {
                return fileName + " (" + n + ")";
            }
            return fileName.substring(0, dot) + " (" + n + ")" + fileName.substring(dot);
        }

        private static String fold(String name) {
            return name.toLowerCase(Locale.ROOT);
        }
    }
}
