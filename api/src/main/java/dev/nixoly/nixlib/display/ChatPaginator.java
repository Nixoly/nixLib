package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.List;
import java.util.Objects;

public final class ChatPaginator {

    private final int pageSize;
    private final String header;
    private final String footer;
    private final String previous;
    private final String next;
    private final String previousDisabled;
    private final String nextDisabled;
    private final String hover;
    private final String command;
    private final String empty;

    private ChatPaginator(Builder builder) {
        this.pageSize = builder.pageSize;
        this.header = builder.header;
        this.footer = builder.footer;
        this.previous = builder.previous;
        this.next = builder.next;
        this.previousDisabled = builder.previousDisabled;
        this.nextDisabled = builder.nextDisabled;
        this.hover = builder.hover;
        this.command = builder.command;
        this.empty = builder.empty;
    }

    public static Builder builder(String pageCommand) {
        return new Builder(pageCommand);
    }

    public int pages(int lines) {
        return Math.max(1, (lines + pageSize - 1) / pageSize);
    }

    public int send(Audience to, List<? extends Component> lines, int page) {
        if (lines.isEmpty()) {
            if (!empty.isEmpty()) {
                to.sendMessage(ColorUtils.translate(empty));
            }
            return 1;
        }
        int pages = pages(lines.size());
        int current = Math.max(1, Math.min(page, pages));
        if (!header.isEmpty()) {
            to.sendMessage(ColorUtils.translate(fill(header, current, pages)));
        }
        int start = (current - 1) * pageSize;
        for (int i = start; i < Math.min(lines.size(), start + pageSize); i++) {
            to.sendMessage(lines.get(i));
        }
        if (!footer.isEmpty() && (pages > 1 || !footer.contains("{arrows}"))) {
            to.sendMessage(footer(current, pages));
        }
        return current;
    }

    Component footer(int current, int pages) {
        Component back = current > 1
                ? button(previous, current - 1, pages)
                : ColorUtils.translate(previousDisabled);
        Component forward = current < pages
                ? button(next, current + 1, pages)
                : ColorUtils.translate(nextDisabled);
        String text = fill(footer, current, pages);
        int split = text.indexOf("{arrows}");
        if (split < 0) {
            return ColorUtils.translate(text);
        }
        return Component.text()
                .append(ColorUtils.translate(text.substring(0, split)))
                .append(back)
                .append(Component.space())
                .append(forward)
                .append(ColorUtils.translate(text.substring(split + "{arrows}".length())))
                .build();
    }

    private Component button(String label, int target, int pages) {
        return ColorUtils.translate(fill(label, target, pages))
                .clickEvent(ClickEvent.runCommand(command.replace("{page}", String.valueOf(target))))
                .hoverEvent(HoverEvent.showText(ColorUtils.translate(fill(hover, target, pages))));
    }

    private static String fill(String template, int page, int pages) {
        return template.replace("{page}", String.valueOf(page)).replace("{pages}", String.valueOf(pages));
    }

    public static final class Builder {

        private final String command;
        private int pageSize = 8;
        private String header = "&8&m          &r &6Page {page}&7/&6{pages} &8&m          ";
        private String footer = "&8&m        &r {arrows} &8&m        ";
        private String previous = "&e«";
        private String next = "&e»";
        private String previousDisabled = "&8«";
        private String nextDisabled = "&8»";
        private String hover = "&7Go to page {page}";
        private String empty = "&7Nothing to show.";

        private Builder(String command) {
            if (command == null || !command.startsWith("/") || !command.contains("{page}")) {
                throw new IllegalArgumentException("page command must start with / and contain {page}: " + command);
            }
            this.command = command;
        }

        public Builder pageSize(int lines) {
            if (lines < 1) {
                throw new IllegalArgumentException("page size must be at least 1");
            }
            this.pageSize = lines;
            return this;
        }

        public Builder header(String template) {
            this.header = Objects.requireNonNull(template, "template");
            return this;
        }

        public Builder footer(String template) {
            this.footer = Objects.requireNonNull(template, "template");
            return this;
        }

        public Builder arrows(String previous, String next, String previousDisabled, String nextDisabled) {
            this.previous = previous;
            this.next = next;
            this.previousDisabled = previousDisabled;
            this.nextDisabled = nextDisabled;
            return this;
        }

        public Builder hover(String template) {
            this.hover = Objects.requireNonNull(template, "template");
            return this;
        }

        public Builder emptyMessage(String text) {
            this.empty = Objects.requireNonNull(text, "text");
            return this;
        }

        public ChatPaginator build() {
            return new ChatPaginator(this);
        }
    }
}
