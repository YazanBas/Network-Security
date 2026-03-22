package com.khaled.rew.response;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

public class BackupService {

    private static final String CACHE_DIR_NAME = "_latest_state";
    private static final String DELETED_RECOVERY_DIR_NAME = "_deleted_recent";

    private final Path backupRoot;
    private final Path cacheRoot;

    public BackupService(Path backupRoot) {
        this.backupRoot = backupRoot.toAbsolutePath().normalize();
        this.cacheRoot = this.backupRoot.resolve(CACHE_DIR_NAME);
    }

    public Path getBackupRoot() {
        return backupRoot;
    }

    public void stagePath(Path sourceRoot, Path path) {
        if (sourceRoot == null || path == null) {
            return;
        }

        Path normalizedRoot = sourceRoot.toAbsolutePath().normalize();
        Path normalizedPath = path.toAbsolutePath().normalize();

        if (!normalizedPath.startsWith(normalizedRoot) || isInsideBackupRoot(normalizedPath)) {
            return;
        }

        try {
            Files.createDirectories(cacheRoot);

            Path relative = normalizedRoot.relativize(normalizedPath);
            Path target = cacheRoot.resolve(relative);

            if (Files.isDirectory(normalizedPath)) {
                Files.createDirectories(target);
                return;
            }

            if (!Files.exists(normalizedPath) || !Files.isRegularFile(normalizedPath)) {
                return;
            }

            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            Files.copy(normalizedPath, target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES);
        } catch (IOException e) {
            System.out.println("Stage failed for " + normalizedPath + " : "
                    + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }

    public void removeEmptyStagedDirectory(Path sourceRoot, Path path) {
        if (sourceRoot == null || path == null) {
            return;
        }

        Path normalizedRoot = sourceRoot.toAbsolutePath().normalize();
        Path normalizedPath = path.toAbsolutePath().normalize();

        if (!normalizedPath.startsWith(normalizedRoot) || isInsideBackupRoot(normalizedPath)) {
            return;
        }

        Path relative = normalizedRoot.relativize(normalizedPath);
        Path cachedPath = cacheRoot.resolve(relative);

        try {
            if (!Files.isDirectory(cachedPath)) {
                return;
            }

            try (var children = Files.list(cachedPath)) {
                if (children.findAny().isPresent()) {
                    return;
                }
            }

            Files.deleteIfExists(cachedPath);
            pruneEmptyParents(cachedPath.getParent());
        } catch (IOException e) {
            System.out.println("Stage cleanup failed for " + normalizedPath + " : "
                    + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }

    public void snapshotDirectory(Path sourceDir, Set<Path> deletedCandidates) {
        if (sourceDir == null) {
            return;
        }

        Path normalizedSourceDir = sourceDir.toAbsolutePath().normalize();
        String timestamp = Instant.now().toString().replace(":", "-");

        try {
            if (!Files.exists(normalizedSourceDir) || !Files.isDirectory(normalizedSourceDir)) {
                System.out.println("SNAPSHOT skipped (sourceDir missing or not a directory): " + normalizedSourceDir);
                return;
            }

            Files.createDirectories(backupRoot);

            Path snapshotRoot = backupRoot.resolve("SNAPSHOT__" + timestamp);
            Files.createDirectories(snapshotRoot);

            int copiedLive = copyLiveTree(normalizedSourceDir, snapshotRoot);
            int restoredDeleted = restoreDeletedCandidates(normalizedSourceDir, snapshotRoot, deletedCandidates);

            System.out.println("SNAPSHOT done. Live files copied: " + copiedLive
                    + ", recovered deleted candidates: " + restoredDeleted
                    + ", destination: " + snapshotRoot);
        } catch (IOException e) {
            System.out.println("SNAPSHOT fatal: " + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }

    private int copyLiveTree(Path sourceDir, Path snapshotRoot) throws IOException {
        final int[] copiedCount = {0};

        Files.walkFileTree(sourceDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (isInsideBackupRoot(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }

                Path relative = sourceDir.relativize(dir);
                Files.createDirectories(snapshotRoot.resolve(relative));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!Files.isRegularFile(file)) {
                    return FileVisitResult.CONTINUE;
                }

                Path relative = sourceDir.relativize(file);
                Path target = snapshotRoot.resolve(relative);
                Path parent = target.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }

                Files.copy(file, target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.COPY_ATTRIBUTES);
                copiedCount[0]++;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                System.out.println("SNAPSHOT visit failed: " + file + " : "
                        + exc.getClass().getSimpleName() + " - " + exc.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });

        return copiedCount[0];
    }

    private int restoreDeletedCandidates(Path sourceDir, Path snapshotRoot, Set<Path> deletedCandidates) throws IOException {
        if (deletedCandidates == null || deletedCandidates.isEmpty() || !Files.exists(cacheRoot)) {
            return 0;
        }

        int restoredCount = 0;
        Path deletedRoot = snapshotRoot.resolve(DELETED_RECOVERY_DIR_NAME);
        Set<Path> uniqueCandidates = new LinkedHashSet<>(deletedCandidates);

        for (Path candidate : uniqueCandidates) {
            if (candidate == null) {
                continue;
            }

            Path normalizedCandidate = candidate.toAbsolutePath().normalize();
            if (!normalizedCandidate.startsWith(sourceDir)) {
                continue;
            }

            Path relative = sourceDir.relativize(normalizedCandidate);
            Path cachedPath = cacheRoot.resolve(relative);
            if (!Files.exists(cachedPath)) {
                continue;
            }

            Path restoreTarget = deletedRoot.resolve(relative);
            restoredCount += copyCachedEntry(cachedPath, restoreTarget);
        }

        return restoredCount;
    }

    private int copyCachedEntry(Path cachedPath, Path targetPath) throws IOException {
        if (Files.isDirectory(cachedPath)) {
            final int[] copiedCount = {0};

            Files.walkFileTree(cachedPath, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    Path relative = cachedPath.relativize(dir);
                    Files.createDirectories(targetPath.resolve(relative));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Path relative = cachedPath.relativize(file);
                    Path restoreTarget = targetPath.resolve(relative);
                    Path parent = restoreTarget.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }

                    Files.copy(file, restoreTarget,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.COPY_ATTRIBUTES);
                    copiedCount[0]++;
                    return FileVisitResult.CONTINUE;
                }
            });

            return copiedCount[0];
        }

        Path parent = targetPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Files.copy(cachedPath, targetPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.COPY_ATTRIBUTES);
        return 1;
    }

    private boolean isInsideBackupRoot(Path path) {
        return path.toAbsolutePath().normalize().startsWith(backupRoot);
    }

    private void pruneEmptyParents(Path start) throws IOException {
        Path current = start;
        while (current != null && !current.equals(cacheRoot) && current.startsWith(cacheRoot)) {
            try (var children = Files.list(current)) {
                if (children.findAny().isPresent()) {
                    break;
                }
            }

            Files.deleteIfExists(current);
            current = current.getParent();
        }
    }
}
