package dev.nixoly.nixlib.perf;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.math.MathStatistics;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

public final class PerfPlugin extends JavaPlugin {

    private final boolean workloadOn = !"off".equalsIgnoreCase(System.getProperty("nixperf.workload", "on"));
    private final int expected = Integer.getInteger("nixperf.players", 100);
    private final int warmupSeconds = Integer.getInteger("nixperf.warmup", 60);
    private final int sampleSeconds = Integer.getInteger("nixperf.sample", 120);
    private double[] samples = new double[4096];
    private int count;
    private long readyAt;
    private long sampleUntil;
    private Workload workload;

    @Override
    public void onEnable() {
        NixLib.bootstrap(this);
        if (workloadOn) {
            workload = new Workload(this);
            workload.start();
        }
        Events.listen(ServerTickEndEvent.class).handler(this::onTickEnd);
        getLogger().info("NixPerf ready, workload=" + (workloadOn ? "on" : "off") + ", waiting for " + expected + " players");
    }

    @Override
    public void onDisable() {
        if (workload != null) {
            workload.stop();
        }
        NixLib.shutdown();
    }

    private void onTickEnd(ServerTickEndEvent event) {
        long now = System.currentTimeMillis();
        int online = Bukkit.getOnlinePlayers().size();
        if (readyAt == 0) {
            if (online >= expected * 95 / 100) {
                readyAt = now + warmupSeconds * 1000L;
                sampleUntil = readyAt + sampleSeconds * 1000L;
                getLogger().info(online + " players online, warming up for " + warmupSeconds + "s");
            }
            return;
        }
        if (now < readyAt) {
            return;
        }
        if (now < sampleUntil) {
            if (count == samples.length) {
                samples = Arrays.copyOf(samples, count * 2);
            }
            samples[count++] = event.getTickDuration();
            return;
        }
        report(online);
        sampleUntil = Long.MAX_VALUE;
        Bukkit.shutdown();
    }

    private void report(int online) {
        double[] sorted = Arrays.copyOf(samples, count);
        Arrays.sort(sorted);
        String text = String.format(Locale.ROOT,
                "workload=%s players=%d ticks=%d mspt-mean=%.3f mspt-p50=%.3f mspt-p95=%.3f mspt-p99=%.3f mspt-max=%.3f %s%n",
                workloadOn ? "on" : "off", online, count, MathStatistics.average(sorted, count),
                MathStatistics.percentileOfSorted(sorted, count, 50), MathStatistics.percentileOfSorted(sorted, count, 95),
                MathStatistics.percentileOfSorted(sorted, count, 99), sorted[count - 1],
                workload == null ? "" : workload.summary());
        getLogger().info(text.trim());
        try {
            Path out = getDataFolder().toPath().resolve("result-" + (workloadOn ? "on" : "off") + ".txt");
            Files.createDirectories(out.getParent());
            Files.writeString(out, text);
        } catch (IOException e) {
            getLogger().warning("Could not write result: " + e.getMessage());
        }
    }
}
