package dev.nixoly.nixlib.input;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class DialogForm {

    private final Component title;
    private final List<Component> body;
    private final List<Field> fields;
    private final Component submit;
    private final Component cancel;
    private final Duration timeout;
    private final boolean closeWithEscape;
    private final Consumer<Response> onSubmit;
    private final Consumer<ChatPrompt.Reason> onCancel;

    private DialogForm(Builder builder, Consumer<Response> onSubmit) {
        this.title = builder.title;
        this.body = List.copyOf(builder.body);
        this.fields = List.copyOf(builder.fields);
        this.submit = builder.submit;
        this.cancel = builder.cancel;
        this.timeout = builder.timeout;
        this.closeWithEscape = builder.closeWithEscape;
        this.onSubmit = onSubmit;
        this.onCancel = builder.onCancel;
    }

    public static Builder builder(String title) {
        return new Builder(ColorUtils.translate(title));
    }

    public static Builder builder(Component title) {
        return new Builder(Objects.requireNonNull(title, "title"));
    }

    public static boolean supported() {
        return PaperDialogs.AVAILABLE;
    }

    void open(Player player) {
        if (PaperDialogs.AVAILABLE) {
            PaperDialogs.show(player, this);
        } else {
            askInChat(player, 0, new HashMap<>());
        }
    }

    private void askInChat(Player player, int index, Map<String, Object> answers) {
        if (index == fields.size()) {
            onSubmit.accept(new Response(answers));
            return;
        }
        Field field = fields.get(index);
        ChatPrompt.Builder<String> prompt = ChatPrompt.ask(player).message(field.label).timeout(timeout).onCancel(onCancel);
        if (field.kind == Kind.NUMBER) {
            prompt.parse(text -> field.parseNumber(text), field.error)
                    .then(value -> {
                        answers.put(field.key, value);
                        askInChat(player, index + 1, answers);
                    });
        } else if (field.kind == Kind.TOGGLE) {
            prompt.parse(Field::parseToggle, field.error)
                    .then(value -> {
                        answers.put(field.key, value);
                        askInChat(player, index + 1, answers);
                    });
        } else {
            prompt.parse(text -> field.maxLength > 0 && text.length() > field.maxLength ? null : text, field.error)
                    .then(value -> {
                        answers.put(field.key, value);
                        askInChat(player, index + 1, answers);
                    });
        }
    }

    enum Kind {
        TEXT,
        NUMBER,
        TOGGLE
    }

    static final class Field {
        final Kind kind;
        final String key;
        final Component label;
        final Component error;
        String initialText = "";
        int maxLength;
        float min;
        float max;
        float step;
        Float initialNumber;
        boolean initialToggle;

        Field(Kind kind, String key, Component label, Component error) {
            this.kind = kind;
            this.key = key;
            this.label = label;
            this.error = error;
        }

        Float parseNumber(String text) {
            try {
                float value = Float.parseFloat(text.trim().replace(',', '.'));
                return value >= min && value <= max ? value : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        static Boolean parseToggle(String text) {
            String value = text.trim().toLowerCase(Locale.ROOT);
            if (value.equals("yes") || value.equals("y") || value.equals("true") || value.equals("on")) {
                return Boolean.TRUE;
            }
            if (value.equals("no") || value.equals("n") || value.equals("false") || value.equals("off")) {
                return Boolean.FALSE;
            }
            return null;
        }
    }

    public static final class Response {

        private final Map<String, Object> values;

        Response(Map<String, Object> values) {
            this.values = Map.copyOf(values);
        }

        public String text(String key) {
            Object value = values.get(key);
            return value == null ? "" : value.toString();
        }

        public float number(String key) {
            Object value = values.get(key);
            return value instanceof Number n ? n.floatValue() : 0F;
        }

        public boolean toggle(String key) {
            return Boolean.TRUE.equals(values.get(key));
        }

        public Map<String, Object> asMap() {
            return values;
        }
    }

    public static final class Builder {

        private final Component title;
        private final List<Component> body = new ArrayList<>();
        private final List<Field> fields = new ArrayList<>();
        private Component submit = Component.text("Submit");
        private Component cancel = Component.text("Cancel");
        private Duration timeout = Duration.ofMinutes(2);
        private boolean closeWithEscape = true;
        private Component invalid = Component.text("That value is not valid, try again.");
        private Consumer<ChatPrompt.Reason> onCancel;

        private Builder(Component title) {
            this.title = title;
        }

        public Builder line(String text) {
            body.add(ColorUtils.translate(text));
            return this;
        }

        public Builder text(String key, String label, String initial, int maxLength) {
            Field field = field(Kind.TEXT, key, label);
            field.initialText = initial == null ? "" : initial;
            field.maxLength = Math.max(0, maxLength);
            return this;
        }

        public Builder number(String key, String label, float min, float max, float step, float initial) {
            if (min >= max) {
                throw new IllegalArgumentException("min must be below max for " + key);
            }
            Field field = field(Kind.NUMBER, key, label);
            field.min = min;
            field.max = max;
            field.step = step;
            field.initialNumber = Math.max(min, Math.min(max, initial));
            return this;
        }

        public Builder toggle(String key, String label, boolean initial) {
            field(Kind.TOGGLE, key, label).initialToggle = initial;
            return this;
        }

        public Builder buttons(String submit, String cancel) {
            this.submit = ColorUtils.translate(submit);
            this.cancel = ColorUtils.translate(cancel);
            return this;
        }

        public Builder invalidMessage(String text) {
            this.invalid = ColorUtils.translate(text);
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = Objects.requireNonNull(timeout, "timeout");
            return this;
        }

        public Builder closeWithEscape(boolean allowed) {
            this.closeWithEscape = allowed;
            return this;
        }

        public Builder onCancel(Consumer<ChatPrompt.Reason> onCancel) {
            this.onCancel = onCancel;
            return this;
        }

        public void open(Player player, Consumer<Response> onSubmit) {
            Objects.requireNonNull(player, "player");
            new DialogForm(this, Objects.requireNonNull(onSubmit, "onSubmit")).open(player);
        }

        private Field field(Kind kind, String key, String label) {
            if (key == null || !key.matches("[a-z0-9_]+")) {
                throw new IllegalArgumentException("field keys must be lowercase letters, digits or _: " + key);
            }
            for (Field existing : fields) {
                if (existing.key.equals(key)) {
                    throw new IllegalArgumentException("duplicate field " + key);
                }
            }
            Field field = new Field(kind, key, ColorUtils.translate(label), invalid);
            fields.add(field);
            return field;
        }
    }

    static final class PaperDialogs {

        static final boolean AVAILABLE;
        private static Method dialogCreate;
        private static Method factoryEmpty;
        private static Method entryBase;
        private static Method entryType;
        private static Method baseBuilder;
        private static Method baseCanClose;
        private static Method baseBody;
        private static Method baseInputs;
        private static Method baseBuild;
        private static Method plainMessage;
        private static Method textInput;
        private static Method textInitial;
        private static Method textMaxLength;
        private static Method textBuild;
        private static Method numberInput;
        private static Method numberStep;
        private static Method numberInitial;
        private static Method numberBuild;
        private static Method boolInput;
        private static Method boolInitial;
        private static Method boolBuild;
        private static Method buttonBuilder;
        private static Method buttonAction;
        private static Method buttonBuild;
        private static Method customClick;
        private static Method confirmation;
        private static Method viewText;
        private static Method viewBoolean;
        private static Method viewFloat;
        private static Method showDialog;
        private static Class<?> callbackType;

        static {
            boolean available;
            try {
                Class<?> dialog = type("io.papermc.paper.dialog.Dialog");
                Class<?> factory = type("io.papermc.paper.registry.RegistryBuilderFactory");
                Class<?> entry = type("io.papermc.paper.registry.data.dialog.DialogRegistryEntry$Builder");
                Class<?> base = type("io.papermc.paper.registry.data.dialog.DialogBase");
                Class<?> baseB = type("io.papermc.paper.registry.data.dialog.DialogBase$Builder");
                Class<?> type = type("io.papermc.paper.registry.data.dialog.type.DialogType");
                Class<?> body = type("io.papermc.paper.registry.data.dialog.body.DialogBody");
                Class<?> input = type("io.papermc.paper.registry.data.dialog.input.DialogInput");
                Class<?> textB = type("io.papermc.paper.registry.data.dialog.input.TextDialogInput$Builder");
                Class<?> numberB = type("io.papermc.paper.registry.data.dialog.input.NumberRangeDialogInput$Builder");
                Class<?> boolB = type("io.papermc.paper.registry.data.dialog.input.BooleanDialogInput$Builder");
                Class<?> button = type("io.papermc.paper.registry.data.dialog.ActionButton");
                Class<?> buttonB = type("io.papermc.paper.registry.data.dialog.ActionButton$Builder");
                Class<?> action = type("io.papermc.paper.registry.data.dialog.action.DialogAction");
                Class<?> view = type("io.papermc.paper.dialog.DialogResponseView");
                Class<?> like = type("net.kyori.adventure.dialog.DialogLike");
                callbackType = type("io.papermc.paper.registry.data.dialog.action.DialogActionCallback");
                dialogCreate = dialog.getMethod("create", Consumer.class);
                factoryEmpty = factory.getMethod("empty");
                entryBase = entry.getMethod("base", base);
                entryType = entry.getMethod("type", type);
                baseBuilder = base.getMethod("builder", Component.class);
                baseCanClose = baseB.getMethod("canCloseWithEscape", boolean.class);
                baseBody = baseB.getMethod("body", List.class);
                baseInputs = baseB.getMethod("inputs", List.class);
                baseBuild = baseB.getMethod("build");
                plainMessage = body.getMethod("plainMessage", Component.class);
                textInput = input.getMethod("text", String.class, Component.class);
                textInitial = textB.getMethod("initial", String.class);
                textMaxLength = textB.getMethod("maxLength", int.class);
                textBuild = textB.getMethod("build");
                numberInput = input.getMethod("numberRange", String.class, Component.class, float.class, float.class);
                numberStep = numberB.getMethod("step", Float.class);
                numberInitial = numberB.getMethod("initial", Float.class);
                numberBuild = numberB.getMethod("build");
                boolInput = input.getMethod("bool", String.class, Component.class);
                boolInitial = boolB.getMethod("initial", boolean.class);
                boolBuild = boolB.getMethod("build");
                buttonBuilder = button.getMethod("builder", Component.class);
                buttonAction = buttonB.getMethod("action", action);
                buttonBuild = buttonB.getMethod("build");
                customClick = action.getMethod("customClick", callbackType, ClickCallback.Options.class);
                confirmation = type.getMethod("confirmation", button, button);
                viewText = view.getMethod("getText", String.class);
                viewBoolean = view.getMethod("getBoolean", String.class);
                viewFloat = view.getMethod("getFloat", String.class);
                showDialog = Audience.class.getMethod("showDialog", like);
                available = true;
            } catch (ClassNotFoundException | NoSuchMethodException e) {
                available = false;
            }
            AVAILABLE = available;
        }

        private PaperDialogs() {
        }

        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(name, false, PaperDialogs.class.getClassLoader());
        }

        static void show(Player player, DialogForm form) {
            try {
                Object dialog = build(form);
                showDialog.invoke(player, dialog);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("could not open a dialog", e);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("could not open a dialog", e.getCause());
            }
        }

        private static Object build(DialogForm form) throws IllegalAccessException, InvocationTargetException {
            List<Object> bodies = new ArrayList<>(form.body.size());
            for (Component line : form.body) {
                bodies.add(plainMessage.invoke(null, line));
            }
            List<Object> inputs = new ArrayList<>(form.fields.size());
            for (Field field : form.fields) {
                inputs.add(input(field));
            }
            Object builder = baseBuilder.invoke(null, form.title);
            baseCanClose.invoke(builder, form.closeWithEscape);
            baseBody.invoke(builder, bodies);
            baseInputs.invoke(builder, inputs);
            Object base = baseBuild.invoke(builder);
            ClickCallback.Options options = ClickCallback.Options.builder().uses(1).lifetime(form.timeout).build();
            Object yes = button(form.submit, customClick.invoke(null, callback((view, audience) -> submitted(form, view)), options));
            Object no = button(form.cancel, customClick.invoke(null, callback((view, audience) -> cancelled(form)), options));
            Object type = confirmation.invoke(null, yes, no);
            Consumer<Object> configure = factory -> {
                try {
                    Object entry = factoryEmpty.invoke(factory);
                    entryBase.invoke(entry, base);
                    entryType.invoke(entry, type);
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw new IllegalStateException("could not build a dialog", e);
                }
            };
            return dialogCreate.invoke(null, configure);
        }

        private static Object input(Field field) throws IllegalAccessException, InvocationTargetException {
            if (field.kind == Kind.NUMBER) {
                Object builder = numberInput.invoke(null, field.key, field.label, field.min, field.max);
                if (field.step > 0) {
                    numberStep.invoke(builder, field.step);
                }
                numberInitial.invoke(builder, field.initialNumber);
                return numberBuild.invoke(builder);
            }
            if (field.kind == Kind.TOGGLE) {
                Object builder = boolInput.invoke(null, field.key, field.label);
                boolInitial.invoke(builder, field.initialToggle);
                return boolBuild.invoke(builder);
            }
            Object builder = textInput.invoke(null, field.key, field.label);
            textInitial.invoke(builder, field.initialText);
            if (field.maxLength > 0) {
                textMaxLength.invoke(builder, field.maxLength);
            }
            return textBuild.invoke(builder);
        }

        private static Object button(Component label, Object action) throws IllegalAccessException, InvocationTargetException {
            Object builder = buttonBuilder.invoke(null, label);
            buttonAction.invoke(builder, action);
            return buttonBuild.invoke(builder);
        }

        private static Object callback(BiConsumer<Object, Object> handler) {
            return Proxy.newProxyInstance(callbackType.getClassLoader(), new Class<?>[]{callbackType}, (proxy, method, args) -> {
                if (method.getName().equals("accept") && args != null && args.length == 2) {
                    handler.accept(args[0], args[1]);
                    return null;
                }
                if (method.getName().equals("equals")) {
                    return proxy == args[0];
                }
                if (method.getName().equals("hashCode")) {
                    return System.identityHashCode(proxy);
                }
                return "DialogFormCallback";
            });
        }

        private static void submitted(DialogForm form, Object view) {
            Map<String, Object> answers = new HashMap<>();
            try {
                for (Field field : form.fields) {
                    Object value;
                    if (field.kind == Kind.NUMBER) {
                        value = viewFloat.invoke(view, field.key);
                    } else if (field.kind == Kind.TOGGLE) {
                        value = viewBoolean.invoke(view, field.key);
                    } else {
                        value = viewText.invoke(view, field.key);
                    }
                    if (value != null) {
                        answers.put(field.key, value);
                    }
                }
            } catch (IllegalAccessException | InvocationTargetException e) {
                NixLib.logger().warning("Could not read dialog response: " + e);
                return;
            }
            form.onSubmit.accept(new Response(answers));
        }

        private static void cancelled(DialogForm form) {
            if (form.onCancel != null) {
                form.onCancel.accept(ChatPrompt.Reason.CANCELLED);
            }
        }
    }
}
