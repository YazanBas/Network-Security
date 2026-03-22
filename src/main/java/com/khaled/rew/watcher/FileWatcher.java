package com.khaled.rew.watcher;

import com.khaled.rew.Config;
import com.khaled.rew.analysis.AlertLevel;
import com.khaled.rew.analysis.EventWindow;
import com.khaled.rew.analysis.RiskScorer;
import com.khaled.rew.analysis.RuleEngine;
import com.khaled.rew.analysis.RuleHit;
import com.khaled.rew.model.FsEvent;
import com.khaled.rew.response.BackupService;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_DELETE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY;
import static java.nio.file.StandardWatchEventKinds.OVERFLOW;

public class FileWatcher implements AutoCloseable {

    private final Path watchDir;
    private final Path backupRoot;
    private final WatchService watchService;
    private final Map<WatchKey, Path> watchedDirectories = new HashMap<>();
    private final ScheduledExecutorService stageExecutor = Executors.newSingleThreadScheduledExecutor();
    private final Map<Path, ScheduledFuture<?>> pendingStages = new ConcurrentHashMap<>();

    private final EventWindow eventWindow;
    private final RuleEngine ruleEngine = new RuleEngine();
    private final RiskScorer riskScorer = new RiskScorer();
    private final BackupService backupService = new BackupService(Config.BACKUP_DIR);

    private Instant lastSnapshotTime = Instant.EPOCH;
    private static final Duration STAGE_DELAY = Duration.ofMillis(300);

    public FileWatcher(Path watchDir) throws IOException {
        this.watchDir = watchDir.toAbsolutePath().normalize();
        this.backupRoot = backupService.getBackupRoot();
        this.watchService = FileSystems.getDefault().newWatchService();
        this.eventWindow = new EventWindow(Duration.ofSeconds(Config.WINDOW_SECONDS));

        registerAll(this.watchDir);
    }

    public void run() {
        System.out.println("Watching directory tree: " + watchDir);
        System.out.println("Backup directory: " + backupRoot);
        System.out.println("Window: last " + Config.WINDOW_SECONDS + " seconds");
        System.out.println();

        while (true) {
            try {
                WatchKey key = watchService.take();
                Path currentDir = watchedDirectories.get(key);
                if (currentDir == null) {
                    key.reset();
                    continue;
                }

                for (WatchEvent<?> event : key.pollEvents()) {
                    WatchEvent.Kind<?> kind = event.kind();
                    if (kind == OVERFLOW) {
                        continue;
                    }

                    Path relative = (Path) event.context();
                    Path fullPath = currentDir.resolve(relative).toAbsolutePath().normalize();

                    if (shouldIgnore(fullPath)) {
                        continue;
                    }

                    FsEvent.Type type = mapKind(kind);

                    if (type == FsEvent.Type.CREATE && Files.isDirectory(fullPath)) {
                        try {
                            registerAll(fullPath);
                        } catch (IOException e) {
                            System.out.println("Directory registration failed for " + fullPath + " : "
                                    + e.getClass().getSimpleName() + " - " + e.getMessage());
                        }
                    }

                    if (type != FsEvent.Type.DELETE) {
                        scheduleStage(fullPath);
                    } else {
                        backupService.removeEmptyStagedDirectory(watchDir, fullPath);
                    }

                    FsEvent fsEvent = new FsEvent(type, fullPath, Instant.now());
                    eventWindow.add(fsEvent);

                    List<RuleHit> hits = ruleEngine.evaluate(eventWindow);
                    AlertLevel level = riskScorer.score(hits);

                    printStatus(level, hits);

                    if (level == AlertLevel.CRITICAL) {
                        triggerSnapshot();
                    }
                }

                if (!key.reset()) {
                    watchedDirectories.remove(key);
                    if (watchedDirectories.isEmpty()) {
                        break;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void triggerSnapshot() {
        flushPendingStages();

        Instant now = Instant.now();
        Duration cooldown = Duration.ofSeconds(Config.SNAPSHOT_COOLDOWN_SECONDS);
        if (Duration.between(lastSnapshotTime, now).compareTo(cooldown) < 0) {
            System.out.println("Snapshot skipped (cooldown active).");
            System.out.println();
            return;
        }

        lastSnapshotTime = now;
        Set<Path> deletedCandidates = eventWindow.recentPathsOfTypes(200, FsEvent.Type.DELETE);
        backupService.snapshotDirectory(watchDir, deletedCandidates);
        System.out.println();
    }

    private void registerAll(Path start) throws IOException {
        if (shouldIgnore(start) || !Files.isDirectory(start)) {
            return;
        }

        Files.walkFileTree(start, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (shouldIgnore(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }

                registerDirectory(dir);
                backupService.stagePath(watchDir, dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void registerDirectory(Path dir) throws IOException {
        WatchKey key = dir.register(watchService, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE);
        watchedDirectories.put(key, dir);
    }

    private void scheduleStage(Path path) {
        if (Files.isDirectory(path)) {
            backupService.stagePath(watchDir, path);
            return;
        }

        final ScheduledFuture<?>[] futureHolder = new ScheduledFuture<?>[1];
        ScheduledFuture<?> future = stageExecutor.schedule(() -> {
            try {
                backupService.stagePath(watchDir, path);
            } finally {
                pendingStages.remove(path, futureHolder[0]);
            }
        }, STAGE_DELAY.toMillis(), TimeUnit.MILLISECONDS);
        futureHolder[0] = future;

        ScheduledFuture<?> previous = pendingStages.put(path, future);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    private void flushPendingStages() {
        Map<Path, ScheduledFuture<?>> snapshot = new HashMap<>(pendingStages);
        pendingStages.clear();

        for (Map.Entry<Path, ScheduledFuture<?>> entry : snapshot.entrySet()) {
            entry.getValue().cancel(false);
            backupService.stagePath(watchDir, entry.getKey());
        }
    }

    private boolean shouldIgnore(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        return normalized.startsWith(backupRoot);
    }

    private FsEvent.Type mapKind(WatchEvent.Kind<?> kind) {
        if (kind == ENTRY_CREATE) {
            return FsEvent.Type.CREATE;
        }
        if (kind == ENTRY_MODIFY) {
            return FsEvent.Type.MODIFY;
        }
        return FsEvent.Type.DELETE;
    }

    private void printStatus(AlertLevel level, List<RuleHit> hits) {
        int total = eventWindow.size();
        long creates = eventWindow.countByType(FsEvent.Type.CREATE);
        long modifies = eventWindow.countByType(FsEvent.Type.MODIFY);
        long deletes = eventWindow.countByType(FsEvent.Type.DELETE);

        System.out.println("total=" + total
                + " (" + Config.WINDOW_SECONDS + "s window) create=" + creates
                + " modify=" + modifies
                + " delete=" + deletes
                + " => LEVEL=" + level);

        for (RuleHit hit : hits) {
            System.out.println("  - " + hit.getRuleName() + ": " + hit.getMessage());
        }
    }

    @Override
    public void close() throws IOException {
        stageExecutor.shutdownNow();
        watchService.close();
    }
}
