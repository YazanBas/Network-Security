

package com.khaled.rew.model;

import java.nio.file.Path;
import java.time.Instant;

/*
  Internal representation of a file-system event.
  This decouples us from WatchService.
 */
public class FsEvent {

    public enum Type {
        CREATE,
        MODIFY,
        DELETE
    }

    private final Type type;
    private final Path path;
    private final Instant timestamp;

    public FsEvent(Type type, Path path, Instant timestamp) {
        this.type = type;
        this.path = path;
        this.timestamp = timestamp;
    }

    public Type getType() {
        return type;
    }

    public Path getPath() {
        return path;
    }

    public Instant getTimestamp() {
        return timestamp;
    }
}
