package com.khaled.rew.analysis;

import com.khaled.rew.Config;
import com.khaled.rew.model.FsEvent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/*
  Runs detection rules over the rolling EventWindow.
 */
public class RuleEngine {

    public List<RuleHit> evaluate(EventWindow window) {
        List<RuleHit> hits = new ArrayList<>();

        int total = window.size();
        long deletes = window.countByType(FsEvent.Type.DELETE);
        long modifies = window.countByType(FsEvent.Type.MODIFY);

        // Rule 1 : Burst of total events
        if (total >= Config.BURST_TOTAL_EVENTS_THRESHOLD) {
            hits.add(new RuleHit(
                    "burst activity",
                    "High event rate: " + total + " events in last " + Config.WINDOW_SECONDS + " seconds",
                    3
            ));
        }

        // Rule 2 : Delete spike
        if (deletes >= Config.DELETE_SPIKE_THRESHOLD) {
            hits.add(new RuleHit(
                    "delete spike",
                    "High delete rate: " + deletes + " deletes in last " + Config.WINDOW_SECONDS + " seconds",
                    3
            ));
        }

        // Rule 3 : Modify burst 
        if (modifies >= Config.MODIFY_BURST_THRESHOLD) {
            hits.add(new RuleHit(
                    "modify burst",
                    "High modify rate: " + modifies + " modifications in last " + Config.WINDOW_SECONDS + " seconds",
                    3
            ));
        }

        // Rule 4: Suspicious extensions 
        Set<Path> recent = window.recentPaths(30);
        for (Path p : recent) {
            String name = p.getFileName().toString();
            String ext = extension(name);

            if ("locked".equals(ext) || "encrypted".equals(ext)) {
                hits.add(new RuleHit(
                        "suspicious extensions",
                        "Suspicious extension detected: ." + ext,
                        3
                ));
                break;
            }
        }

        return hits;
    }

    private static String extension(String name) {
        int idx = name.lastIndexOf('.');
        if (idx < 0 || idx == name.length() - 1) return "";
        return name.substring(idx + 1).toLowerCase();
    }
}
