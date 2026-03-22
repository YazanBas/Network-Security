package com.khaled.rew.analysis;

import com.khaled.rew.model.FsEvent;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// Maintains a rolling window of recent file-system events 
 
public class EventWindow {

    private final Duration windowSize;
    private final List<FsEvent> events = new ArrayList<>();

    public EventWindow(Duration windowSize) {
        this.windowSize = windowSize;
    }

    public synchronized void add(FsEvent event) {
        events.add(event);
        purgeOldEvents();
    }

    private void purgeOldEvents() {
        Instant cutoff = Instant.now().minus(windowSize);

        Iterator<FsEvent> it = events.iterator();
        while (it.hasNext()) {
            FsEvent e = it.next();
            if (e.getTimestamp().isBefore(cutoff)) {
                it.remove();
            }
        }
    }

    public synchronized int size() {
        purgeOldEvents();
        return events.size();
    }

    public synchronized long countByType(FsEvent.Type type) {
        purgeOldEvents();
        long count = 0;
        for (FsEvent e : events) {
            if (e.getType() == type) count++;
        }
        return count;
    }

    /*
      Returns up to maxCount unique paths from the most recent events in the window.
      Most-recent events are prioritized.
     */
    public synchronized Set<Path> recentPaths(int maxCount) {
        purgeOldEvents();

        LinkedHashSet<Path> set = new LinkedHashSet<>();
        for (int i = events.size() - 1; i >= 0 && set.size() < maxCount; i--) {
            set.add(events.get(i).getPath());
        }
        return set;
    }

    /*
      Returns up to maxCount unique paths from the most recent events in the window,
      filtered by allowed event types (CREATE/MODIFY only).
     */
    public synchronized Set<Path> recentPathsOfTypes(int maxCount, FsEvent.Type... allowedTypes) {
        purgeOldEvents();

        LinkedHashSet<Path> set = new LinkedHashSet<>();
        for (int i = events.size() - 1; i >= 0 && set.size() < maxCount; i--) {
            FsEvent e = events.get(i);
            if (isAllowed(e.getType(), allowedTypes)) {
                set.add(e.getPath());
            }
        }
        return set;
    }

    private boolean isAllowed(FsEvent.Type t, FsEvent.Type... allowed) {
        for (FsEvent.Type a : allowed) {
            if (t == a) return true;
        }
        return false;
    }
}
