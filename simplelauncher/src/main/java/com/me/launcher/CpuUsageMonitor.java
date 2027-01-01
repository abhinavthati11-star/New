package com.me.launcher;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

final class CpuUsageMonitor {
    private long previousTotal = -1;
    private long previousIdle = -1;

    synchronized float samplePercent() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = reader.readLine();
            if (line == null || !line.startsWith("cpu ")) return Float.NaN;
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5) return Float.NaN;

            long total = 0;
            for (int i = 1; i < Math.min(fields.length, 9); i++) {
                total += Long.parseLong(fields[i]);
            }
            long idle = Long.parseLong(fields[4]);
            if (fields.length > 5) idle += Long.parseLong(fields[5]);

            if (previousTotal < 0) {
                previousTotal = total;
                previousIdle = idle;
                return Float.NaN;
            }

            long totalDelta = total - previousTotal;
            long idleDelta = idle - previousIdle;
            previousTotal = total;
            previousIdle = idle;
            if (totalDelta <= 0) return Float.NaN;
            return Math.max(0f, Math.min(100f,
                    (totalDelta - idleDelta) * 100f / totalDelta));
        } catch (IOException | NumberFormatException | SecurityException error) {
            return Float.NaN;
        }
    }
}
