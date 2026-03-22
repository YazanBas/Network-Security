package com.khaled.rew;


import com.khaled.rew.watcher.FileWatcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/*
  Application entry point.
 */
public class Main {

    public static void main(String[] args) {
        // Allow optional override of watch directory
        Path watchDir = (args.length > 0)
                ? Path.of(args[0])
                : Config.WATCH_DIR;

        try {
            // Ensure required directories exist
            Files.createDirectories(watchDir);
            Files.createDirectories(Config.BACKUP_DIR);

            // Start watching
            try (FileWatcher watcher = new FileWatcher(watchDir)) {
                watcher.run();
            }

        } catch (IOException e) {
            System.err.println("ERROR : Failed to start application");
            e.printStackTrace();
        }
    }
}
