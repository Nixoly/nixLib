package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.NixLib;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class Sidebar {

    public static final int MAX_LINES = 15;

    private static final String OBJECTIVE = "nixlib_sidebar";
    private static final String[] ENTRIES = new String[MAX_LINES];
    private static final Map<UUID, Sidebar> ACTIVE = new ConcurrentHashMap<>();
    private static NixLib owner;

    static {
        for (int i = 0; i < MAX_LINES; i++) {
            ENTRIES[i] = "§" + Integer.toHexString(i) + "§r";
        }
    }

    private final UUID playerId;
    private final Scoreboard board;
    private final Objective objective;
    private final Team[] teams = new Team[MAX_LINES];
    private final Component[] lines = new Component[MAX_LINES];
    private final boolean shared;
    private Component title;
    private int size;
    private boolean closed;

    private Sidebar(Player player, Component title, boolean supported, boolean reuse) {
        this.playerId = player.getUniqueId();
        this.title = title;
        if (!supported) {
            this.board = null;
            this.objective = null;
            this.shared = false;
            return;
        }
        Scoreboard current = player.getScoreboard();
        this.shared = reuse && current != Bukkit.getScoreboardManager().getMainScoreboard();
        this.board = shared ? current : Bukkit.getScoreboardManager().getNewScoreboard();
        Objective stale = board.getObjective(OBJECTIVE);
        if (stale != null) {
            stale.unregister();
        }
        this.objective = board.registerNewObjective(OBJECTIVE, "dummy", title);
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        if (NixLib.isBootstrapped() && NixLib.get().capabilities().supportsBlankScoreNumbers()) {
            objective.numberFormat(NumberFormat.blank());
        }
        if (!shared) {
            player.setScoreboard(board);
        }
    }

    public static Sidebar show(Player player, Component title) {
        return show(player, title, false);
    }

    public static Sidebar show(Player player, Component title, boolean reuseScoreboard) {
        Objects.requireNonNull(title, "title");
        boolean supported = !NixLib.isBootstrapped() || NixLib.get().capabilities().supportsCustomScoreboards();
        Sidebar previous = ACTIVE.remove(player.getUniqueId());
        if (previous != null) {
            previous.close();
        }
        closeOnShutdown();
        Sidebar sidebar = new Sidebar(player, title, supported, reuseScoreboard);
        ACTIVE.put(player.getUniqueId(), sidebar);
        return sidebar;
    }

    private static synchronized void closeOnShutdown() {
        if (NixLib.isBootstrapped() && owner != NixLib.get()) {
            owner = NixLib.get();
            owner.onShutdown(() -> ACTIVE.values().forEach(Sidebar::close));
        }
    }

    public static Sidebar of(UUID playerId) {
        return ACTIVE.get(playerId);
    }

    public static void forget(UUID playerId) {
        Sidebar sidebar = ACTIVE.remove(playerId);
        if (sidebar != null) {
            sidebar.closed = true;
        }
    }

    public boolean isShared() {
        return shared;
    }

    public boolean isDisplayed() {
        return board != null && !closed;
    }

    public UUID playerId() {
        return playerId;
    }

    public Component title() {
        return title;
    }

    public int size() {
        return size;
    }

    public Component line(int index) {
        return index < size ? lines[index] : null;
    }

    public void title(Component title) {
        Objects.requireNonNull(title, "title");
        if (title.equals(this.title)) {
            return;
        }
        this.title = title;
        if (isDisplayed()) {
            objective.displayName(title);
        }
    }

    public void lines(List<Component> content) {
        if (content.size() > MAX_LINES) {
            throw new IllegalArgumentException("a sidebar holds at most " + MAX_LINES + " lines, got " + content.size());
        }
        for (int i = 0; i < content.size(); i++) {
            write(i, content.get(i));
        }
        shrink(content.size());
    }

    public void line(int index, Component text) {
        if (index < 0 || index >= MAX_LINES) {
            throw new IndexOutOfBoundsException("line " + index + " outside 0.." + (MAX_LINES - 1));
        }
        for (int i = size; i < index; i++) {
            write(i, Component.empty());
        }
        write(index, text);
    }

    public void removeLine(int index) {
        if (index < 0 || index >= size) {
            return;
        }
        for (int i = index; i < size - 1; i++) {
            write(i, lines[i + 1]);
        }
        shrink(size - 1);
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        ACTIVE.remove(playerId, this);
        if (board == null) {
            return;
        }
        if (shared) {
            objective.unregister();
            for (Team team : teams) {
                if (team != null) {
                    team.unregister();
                }
            }
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player != null && player.getScoreboard() == board) {
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }

    private void write(int index, Component text) {
        Objects.requireNonNull(text, "text");
        if (index < size && text.equals(lines[index])) {
            return;
        }
        lines[index] = text;
        if (index >= size) {
            size = index + 1;
            if (isDisplayed()) {
                objective.getScore(ENTRIES[index]).setScore(MAX_LINES - index);
            }
        }
        if (isDisplayed()) {
            team(index).prefix(text);
        }
    }

    private void shrink(int newSize) {
        for (int i = newSize; i < size; i++) {
            lines[i] = null;
            if (isDisplayed()) {
                board.resetScores(ENTRIES[i]);
            }
        }
        if (newSize < size) {
            size = newSize;
        }
    }

    private Team team(int index) {
        Team team = teams[index];
        if (team == null) {
            String name = "nixlib_line_" + index;
            team = board.getTeam(name);
            if (team == null) {
                team = board.registerNewTeam(name);
            }
            team.addEntry(ENTRIES[index]);
            teams[index] = team;
        }
        return team;
    }
}
