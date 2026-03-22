package com.khaled.rew;

import java.nio.file.Path;
import java.nio.file.Paths;

/*
  Central configuration for the project.
 */
public final class Config {

    public static final Path WATCH_DIR  = Paths.get("watch_dir");
    public static final Path BACKUP_DIR = Paths.get("backup_dir");

    // Window size (seconds) used for behavior analysis
    public static final int WINDOW_SECONDS = 10;

    // Simple rules thresholds
    public static final int BURST_TOTAL_EVENTS_THRESHOLD = 25;
    public static final int DELETE_SPIKE_THRESHOLD = 10;
    public static final int MODIFY_BURST_THRESHOLD = 20;

    // Prevent duplicate snapshots for the same event storm.
    public static final int SNAPSHOT_COOLDOWN_SECONDS = 20;

    private Config() {}
}
