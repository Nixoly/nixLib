# nixLib

A small-ish utility library for Paper/Folia/Canvas plugins. Born out of the
"every project ends up rewriting the same config loader and GUI builder"
pain. It is NMS-free, ships its own annotation-driven config system and runs
the same code on plain Bukkit, Folia and CraftCanvasMC.

Target server range: **Minecraft 1.16.5 - latest**. Modern features (Folia
regions, newer persistent data API) require **1.19.4+**, older versions fall
back through `ServerCapabilities`.

## Modules

- `nixlib-api` - the actual library. Add this to your plugin.
- `nixlib-core` - Bukkit-side implementations (BukkitScheduler, GUI listener,
  PlaceholderAPI bridge). Shade it together with `api`.
- `nixlib-folia` - Folia/Canvas region-aware scheduler. Optional. Shade it if
  you want to support multithreaded servers.

## Getting it (Gradle)

GitHub Releases (modular jars — primary):

```kotlin
repositories {
    mavenCentral()
    exclusiveContent {
        forRepositories(
            ivy {
                url = uri("https://github.com/Nixoly/nixLib/releases/download/2.3.0")
                patternLayout { artifact("[artifact]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        )
        filter { includeGroup("dev.nixoly.nixLib") }
    }
}

dependencies {
    implementation("dev.nixoly.nixLib:api:2.3.0")
    implementation("dev.nixoly.nixLib:core:2.3.0")
    implementation("dev.nixoly.nixLib:folia:2.3.0")
}
```

Every semver tag push runs `.github/workflows/release.yml` — builds `api`, `core`, `folia` and uploads all jars to GitHub Releases plus GitHub Packages (`https://maven.pkg.github.com/Nixoly/nixLib`).

Local dev: `./gradlew publishAllToMavenLocal` then `mavenLocal()` with the same `dev.nixoly.nixLib:<module>:<version>` coordinates.

Relocate it into your own package when shading so two plugins using nixLib at
different versions don't fight each other:

```kotlin
tasks.shadowJar {
    relocate("dev.nixoly.nixlib", "your.plugin.libs.nixlib")
}
```

## Bootstrap

Call `NixLib.bootstrap(this)` once in `onEnable()` and `NixLib.shutdown()` in
`onDisable()`. That wires up the scheduler and version detection.

```java
public final class MyPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        NixLib.bootstrap(this);
    }

    @Override
    public void onDisable() {
        NixLib.shutdown();
    }
}
```

## Threads and async IO

Anything that touches disk, a database or the network runs on the library's own IO pool, never on
the server thread and never on the shared ForkJoin pool. The pool is created by `bootstrap` (size it
with `NixLib.bootstrap(this, threads)`) and drained by `shutdown`. Bukkit calls stay on the thread
that owns the player, entity or region.

On servers with Java 21 or newer that work runs on virtual threads, so a slow query no longer makes
other IO wait. Passing a thread count keeps a fixed pool. `NixLib.get().onShutdown(task)` runs
something at the start of `shutdown`, before the IO threads stop.

```java
Futures.onEntity(Futures.io(() -> loadFromDisk(id)), player)
        .thenAccept(data -> player.sendMessage(data.summary()));

config.reloadAsync();
db.queryManyAsync("SELECT ...", Row::read);
```

`Futures.onGlobal`, `onRegion` and `onEntity` hop a result back to the right thread, and
`logFailure(future, "saving homes")` makes sure a failed future ends up in the log instead of
vanishing. The blocking variants (`load`, `save`, `query`) still exist. Once the server is ticking,
calling one on the server thread logs one warning per call site. `ThreadGuard.mode(Mode.THROW)`
turns that into an exception for tests, `Mode.OFF` silences it.

## Config

Annotation-driven. Fields are filled from disk, defaults are written back, and
the file keeps its comments after a save. Schema version + per-step migration
is built in.

```java
@ConfigVersion(value = 2, key = "config-version")
public final class MyConfig extends Config {

    @Path("messages.prefix")
    @Comment("Prefix shown in front of every plugin message.")
    public String prefix = "&6[MyPlugin]&r ";

    @Path("limits.max-homes")
    @Comment({"How many /home entries a player may have.", "Capped at 50."})
    @Range(min = 1, max = 50)
    public int maxHomes = 3;

    @Path("server-type")
    @OneOf({"survival", "creative", "skyblock"})
    public String serverType = "survival";

    @Override
    protected void registerMigrations(MigrationRegistry registry) {
        registry.register(1, 2, ctx -> {
            // old key 'max_homes' -> nested limits.max-homes
            Object legacy = ctx.root().remove("max_homes");
            if (legacy != null) Nodes.set(ctx.root(), "limits.max-homes", legacy);
        });
    }
}
```

```java
MyConfig cfg = new MyConfig();
cfg.load(getDataFolder().toPath().resolve("config.yml"));
for (String w : cfg.warnings()) getLogger().warning(w);
```

If a key is missing, mistyped or fails its validator, the default value is
kept and a warning is added to `cfg.warnings()`. The plugin never crashes
because somebody wrote `max-homes: banana`.

`ConfigWatcher` reloads files when someone edits them on disk. One daemon thread
watches every registered file, waits for writes to settle (500 ms by default) and
runs the reload on the global region. A file whose content did not actually
change is skipped, so the write-back `load` does is not seen as an edit, and a
broken file keeps the previous values with a warning in the console.

```java
ConfigWatcher watcher = ConfigWatcher.start(this)
        .watch(cfg, () -> getLogger().info("config.yml reloaded"))
        .watch(getDataFolder().toPath().resolve("lang"), messages::reload);

watcher.close();   // onDisable
```

`ConfigFile` is the version without a config class: the file in your jar is the template, missing
keys are added on load, and you read values by path. A file that already has every key is left alone,
so comments an owner added stay. After a version change the old file is kept as
`config.<version>.bak`. When a rewrite would drop a value or a comment, for example a misspelt key,
the file is kept as `config.old.bak` first. A file that is not valid YAML is copied to
`config.broken.bak` and the defaults are used until it is fixed.

Errors name the line and never quote the file, so passwords stay out of the log. `SyncOptions` handles
the awkward files: `migrate((user, bundled) -> ...)` rewrites an old file before it is merged, and
`secret("password")` hides that key in backups. A file with secrets that would lose a value is left as
it is, with a warning.

```java
ConfigFile config = ConfigFile.load(this, "config.yml")
        .onReload(view -> applySettings(view));

int homes = config.view().getInt("limits.max-homes", 3);
Duration window = config.view().getDuration("combat.window", Duration.ofSeconds(15));
for (ConfigView arena : config.view().sections("arenas")) {
    load(arena.getString("name", "arena"));
}

ConfigWatcher.start(this).watch(config);
```

## Messages

Lang files under `lang/` in the plugin jar are copied to the data folder and
kept in sync through `TemplateSync`: new keys show up after an update, edited
lines stay as the server owner left them, and extra files they drop into the
folder are loaded too. Each player gets the file matching their client
language (`tr_tr`, then `tr`, then the default), the console gets the default.

```yaml
# lang/en.yml
prefix: "<gold>[Homes]</gold> "
home:
  set: "{prefix}&aHome <white>{name}</white> saved."
  help:
    - "&e/home set <name>"
    - "&e/home <name>"
```

```java
Messages messages = Messages.builder(this).folder("lang").defaultLocale("en").build();

messages.send(player, "home.set", "name", homeName);
List<Component> help = messages.lines(player, "home.help");
```

Placeholder values are inserted as plain text, so a home called `<red>x` or
`&kx` shows up literally. Pass a `Component` when you want formatting. An empty
message sends nothing, which lets server owners turn single lines off; a missing
key prints the key itself and logs one warning. Placeholders also work inside
`<click>`, `<hover>` and `<insert>` tags. A broken file only affects its own language.

`language(() -> config.language)` uses one language for the whole server, `fileName("lang_{locale}.yml")`
and `versionKey(...)` fit existing files, and `percentPlaceholders()` also reads `%name%`.
`raw(player, key)` returns the text as written, for menu titles and the like.

## Scheduler

One interface, three runtimes. Pick a method based on *what the task touches*,
not what server it runs on - nixLib routes the rest.

```java
Scheduler sched = NixLib.get().scheduler();

sched.runGlobalLater(() -> Bukkit.broadcast(...), 20L);
sched.runAt(player.getLocation(), () -> player.teleport(spawn));
sched.runFor(entity, () -> entity.remove());
sched.runAsync(() -> writeToDatabase());
```

On paper/spigot it falls back to the standard BukkitScheduler. On Folia and
Canvas it uses the region-aware scheduler so you don't `IllegalStateException`
yourself on every teleport.

`GuardedScheduler.create(plugin)` wraps the same interface for plugins that shut down in steps. Once
the plugin is disabled or `stop()` was called, new tasks are refused and tasks that were already
queued do nothing. A task that throws is logged instead of breaking a timer.

## World (Folia / Canvas safe block reads)

Packet listeners and async tasks must not call `World#rayTraceBlocks` or other
block APIs on Folia and Canvas — the Netty thread is not the owning region
thread and you get `getCurrentWorldData() is null` style failures.

`WorldThreadAccess` tells you whether the current thread may read blocks for an
entity or chunk. On Paper/Spigot that is the main thread; on Folia/Canvas it
uses Moonrise `TickThread.isTickThreadFor`.

`CachedBlockRayTrace` wraps a solid-block line-of-sight probe with a per-player
cache:

```java
Scheduler sched = NixLib.get().scheduler();

// Read is cache-only on every thread: it never raycasts inline
boolean blockTargeted = CachedBlockRayTrace.solidBlockInReach(player, 5.0);

// Keep cache warm from movement / use packets while gliding
CachedBlockRayTrace.refreshIfStale(sched, player, 5.0);

// On quit
CachedBlockRayTrace.clear(player.getUniqueId());
```

`solidBlockInReach` never calls `rayTraceBlocks` itself — it only reads the
per-player cache, so it is free to call from a server, region, or Netty thread.
The raycast happens exclusively inside `refreshIfStale`, which probes inline on
a safe thread and otherwise schedules the read onto the owning region/main
thread. Each cache entry remembers the eye position and view angles from its
last probe: while the player keeps looking the same way (under 2 degrees of
rotation and half a block of movement), no new raycast fires at all, and even
after the view changes probes are limited to one per 250 ms per entity — on
every thread, inline included. A stale entry whose view snapshot still matches
keeps serving its cached answer; when the cache is missing or older than
300 ms with a changed view, `solidBlockInReach` returns `true` (assume
block-target) so callers can skip detections instead of throwing or
false-flagging.

## GUI

```java
Gui gui = new Gui("Shop", 3);
gui.border(ItemBuilder.of(Material.BLACK_STAINED_GLASS_PANE).name(" ").build());
gui.setItem(13,
    ItemBuilder.of(Material.DIAMOND).name("&bBuy diamond").lore("&7Costs 100 coins").build(),
    ctx -> {
        ctx.player().sendMessage(ColorUtils.parse("&aBought!"));
        ctx.close();
    });
gui.open(player);
```

For paginated content there is `PagedGui`. Register the listener once with
`GuiManager.register(this)` after `NixLib.bootstrap`.

A few things happen for you so menus stay cheap and keep the client in sync:

- Opening or closing a menu from inside a click handler (`gui.open`, `ctx.close()`,
  `GuiNavigation.close(player)`) runs on the next tick. Bukkit does not allow it in the middle of
  `InventoryClickEvent`, and if one click asks for several menus only the last one opens. Call
  `GuiNavigation.close(player)` instead of `player.closeInventory()` in your own handlers.
- When a menu closes for good, the player's inventory and cursor are resent on the next tick so
  nothing the client predicted during the menu survives into its own inventory.
- Each player gets one handled click per 150 ms; faster clicks are cancelled without running
  handlers, and the double-click that follows a click never repeats it. Change it per menu with
  `gui.clickCooldown(Duration.ofMillis(...))`, `Duration.ZERO` turns it off.
- `Gui.from(inventory)` tells you whether an inventory is a menu without the block state copy
  Paper's `getHolder()` makes, so it is safe in listeners that see every chest click.
- `ConfigItem.build` reuses an item built in the last minute when the section renders to the same
  text, so reopening a menu only rebuilds the items whose placeholders changed. You always get your
  own copy of the stack.

When a menu has many entries, let it build each one the first time its page is shown:

```java
paged.entries(warps.size(), index -> GuiItem.of(icon(warps.get(index)), ctx -> warps.get(index).visit(ctx.player())));
```

Large database-backed menus can build only the visible slice with
`entryWindow(firstEntry, totalEntries)`. Add that page's entries, then open the
matching page; `totalPages()` still reflects the full result count without
allocating an item for every row.

## Database

HikariCP pools with a small query layer. The pool name is what Hikari prints in the console and
what the worker threads are called; set it to whatever the plugin wants, otherwise it defaults to
the plugin name. Nothing is logged under nixLib's name.

```java
JdbcDatabase db = JdbcDatabase.builder(DatabaseType.SQLITE)
        .file(getDataFolder().toPath().resolve("data.db"))
        .poolName("Homes")
        .build();

JdbcDatabase remote = JdbcDatabase.builder(DatabaseType.POSTGRESQL)
        .host("db.local")
        .database("survival")
        .credentials("mc", "secret")
        .maximumPoolSize(8)
        .poolName(getName())
        .build();
```

Or straight from `config.yml`:

```yaml
database:
  type: mariadb          # sqlite, h2, mysql, mariadb, postgresql, sqlserver
  file: data.db          # sqlite / h2, relative to the data folder
  host: localhost
  port: 3306
  database: survival
  username: mc
  password: secret
  pool:
    maximum-size: 10
    connection-timeout-ms: 5000
  properties:
    useSSL: false
```

```java
JdbcDatabase db = JdbcDatabase.fromConfig(getConfig().getConfigurationSection("database").getValues(false),
        getDataFolder().toPath()).poolName(getName()).build();
```

| Type | Driver to add | Bundled with Paper |
|---|---|---|
| `sqlite` | `org.xerial:sqlite-jdbc` | yes |
| `mysql` | `com.mysql:mysql-connector-j` | yes |
| `mariadb` | `org.mariadb.jdbc:mariadb-java-client` | no |
| `postgresql` | `org.postgresql:postgresql` | no |
| `h2` | `com.h2database:h2` | no |
| `sqlserver` | `com.microsoft.sqlserver:mssql-jdbc` | no |

Drivers that Paper does not ship go into plugin.yml `libraries:` or the shaded jar. A missing
driver fails with a message naming the coordinate instead of a Hikari stack trace.

```java
db.execute("CREATE TABLE IF NOT EXISTS homes (owner TEXT, name TEXT, world TEXT, x REAL, y REAL, z REAL)");

QueryBuilder q = QueryBuilder.select("name", "world", "x", "y", "z")
        .from("homes")
        .where("owner = ?", player.getUniqueId().toString());

List<Home> homes = db.queryMany(q.sql(), rs -> new Home(
        rs.getString("name"),
        rs.getString("world"),
        rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z")
), q.parameters());
```

Transactions, batches, generated keys and upserts:

```java
db.transaction(connection -> {
    // one connection, committed when this returns, rolled back if it throws
    return null;
});

db.batch("INSERT INTO kills (killer, victim) VALUES (?, ?)", rows);   // one round trip, all or nothing
long id = db.insert("INSERT INTO reports (body) VALUES (?)", text);   // generated key

// INSERT ... ON CONFLICT / ON DUPLICATE KEY / MERGE, whichever the database speaks
db.upsert("stats", List.of("uuid"), List.of("uuid", "kills", "deaths"), uuid, kills, deaths);
```

Every call has an `*Async` twin running on the database's own workers. On a network database those
run side by side, so two `updateAsync` calls can finish in either order. Put writes that belong
together in one `transaction`, or use `RecordTable`, which keeps the writes to a row in order.

The workers are drained during shutdown, and the close itself can stay off the server thread:

```java
db.closeAsync(Duration.ofSeconds(2));
```

SQLite always runs on one connection because the driver serializes writes. Network databases get
finite connect and socket timeouts so an unreachable server cannot hold shutdown indefinitely.
`SqliteDatabase` and `MysqlDatabase` still work as before and take an optional pool name.

### Schema migrations

Put numbered scripts in the jar (`V1__create_homes.sql`, `V2__add_world.sql`) and
`SchemaMigrator` applies the ones the database has not seen yet, each in its own
transaction, and records them in a history table. A script named for a dialect
(`V2__add_world.postgresql.sql`) wins over the plain one on that database. Steps
that need Java code go in with `step`.

```java
SchemaMigrator.Result result = SchemaMigrator.builder(db, "homes_schema")
        .resources(this, "db/migrations")
        .step(3, "backfill coins", connection -> {
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("UPDATE homes SET coins = 0 WHERE coins IS NULL");
            }
        })
        .run();
result.warnings().forEach(getLogger()::warning);
```

A failing migration rolls back and stops the run with the version in the
message. Editing a script after it ran only produces a warning, so a fixed typo
in an old file does not lock anyone out. When several servers share a database,
start one of them first after an update.

## Player data

`PlayerDataStore<T>` keeps one value per online player in memory and writes changed values back in
batches. A quick rejoin never reads an old row: a load that comes before the save of the quit is done
gets the same object. The loader and the saver run on threads of their own, so make them safe to run
at the same time.

```java
PlayerDataStore<Stats> stats = PlayerDataStore.<Stats>builder("Stats")
        .loader(id -> db.queryOne("SELECT kills, deaths FROM stats WHERE uuid = ?", Stats::read, id.toString())
                .orElseGet(Stats::new))
        .saver(new PlayerDataStore.Saver<>() {
            @Override
            public void save(UUID id, Stats s) {
                db.upsert("stats", List.of("uuid"), List.of("uuid", "kills", "deaths"), id.toString(), s.kills, s.deaths);
            }

            @Override
            public void saveAll(Map<UUID, Stats> changed) {
                db.batch("REPLACE INTO stats (uuid, kills, deaths) VALUES (?, ?, ?)", Stats.rows(changed));
            }
        })
        .flushEvery(Duration.ofMinutes(2))
        .build();
stats.bind(this);

stats.modify(player.getUniqueId(), s -> s.kills++);
Stats mine = stats.get(player.getUniqueId());

stats.close(Duration.ofSeconds(10));   // onDisable
```

`bind` loads during `AsyncPlayerPreLoginEvent`, so the value is ready by the time the player joins;
a load that fails or takes longer than `loginTimeout` refuses the login instead of letting the
player in with empty data. Quits unload. Only values touched through `modify` or `markDirty` are
written, and a failed save stays dirty for the next flush. When a batch fails, its values are saved one
by one, so one bad value does not hold back the others. `close` returns `false` and logs the ids when
something could not be saved. `get` never blocks and never allocates.

### Several servers, one database

With a lock, only one server works on a player's data at a time. When the player switches servers,
the new one asks the old one to save and let go, then loads. Without it the new server can read the
row before the old one has written it.

```java
RedisLock lock = RedisLock.builder("stats").address("127.0.0.1", 6379).connect();

PlayerDataStore<Stats> stats = PlayerDataStore.<Stats>builder("Stats")
        .loader(this::loadStats)
        .saver(this::saveStats)
        .lock(lock, Duration.ofSeconds(8))
        .build();

stats.close(Duration.ofSeconds(10));   // onDisable, store first
lock.close();
```

Use the same prefix on every server that shares the data, and give every store a lock with a prefix of
its own. If the old server does not let go in time the login is refused. A crashed server keeps its
players locked until `expiry` runs out, 30 seconds by default. Once the data moved on, `modify` on the
old server returns `false` and changes nothing. If the switch fails and the player stays, the old
server loads the data again. Jedis is `compileOnly`, so shade Jedis 8 yourself. `DataLock` is the
interface to implement for something else than Redis.

## Sidebar and HUD

`Sidebar` gives each player their own scoreboard with up to 15 lines. Lines live in team prefixes,
so changing a line sends one packet and unchanged lines send nothing; there is no flicker. On Paper
1.20.4+ the score numbers on the right are hidden. Folia and Canvas have no per-player scoreboards,
so there the sidebar keeps its state without showing anything.

```java
Sidebar sidebar = Sidebar.show(player, ColorUtils.miniMessage("<gold>Survival"));
sidebar.lines(List.of(
        ColorUtils.parse("&7Kills: &f" + kills),
        Component.empty(),
        ColorUtils.parse("&eplay.example.net")));
sidebar.line(0, ColorUtils.parse("&7Kills: &f" + (kills + 1)));

Sidebar.forget(player.getUniqueId());   // on quit
```

`Hud` covers the other text slots. Action bars normally fade after two seconds; `Hud.actionBar`
keeps one up for as long as you ask. Timed boss bars hide themselves and can drain their progress.
All of it runs on one shared timer that stops when nobody has anything showing.

```java
Hud.actionBar(player, Component.text("In combat"), Duration.ofSeconds(15));
Hud.bossBar(player, BossBar.bossBar(Component.text("Event ends"), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS),
        Duration.ofMinutes(5), true);
Hud.title(player, Component.text("Round 2"), Component.text("Fight!"));
```

`SharedBossBar` is one bar for everyone who should see it. Text and progress can differ per player,
and joins, quits and the filter are handled for you.

```java
SharedBossBar bar = SharedBossBar.builder(player -> Component.text("Event: " + score(player)))
        .progress(player -> event.progress())
        .visibleTo(player -> player.getWorld().equals(arena))
        .refreshEvery(Duration.ofSeconds(1))
        .start();

bar.close();   // onDisable
```

`Countdown` counts whole seconds on the global region, or on an entity's own scheduler with
`startFor(entity)`. If the entity leaves, the countdown cancels and `onCancel` runs.

```java
Countdown.seconds(10)
        .onTick(left -> Hud.actionBar(player, Component.text("Starting in " + left), Duration.ofSeconds(1)))
        .onFinish(arena::start)
        .onCancel(arena::reset)
        .startFor(player);
```

## Holograms

Floating text and items made of display entities, without packets or armor stands.

```java
Hologram shop = Hologram.at(location)
        .text("&6&lShop", "<gray>Right click to open")
        .item(new ItemStack(Material.EMERALD))
        .viewDistance(32)
        .onClick(menu::open)
        .show();

shop.line(1, "<red>Closed");
shop.moveTo(other);
shop.close();
```

Text lines next to each other share one entity, and changing a line updates it in place. `onlyFor(player)`
makes a personal hologram, with `showTo` and `hideFrom` to change who sees it. The entities are never
saved with the world, come back when their chunk loads, and are removed by `NixLib.shutdown()`.
Display entities need a 1.19.4+ server; on older ones the hologram keeps its lines and shows nothing.

## Regions

`Cuboid` is an immutable block box with `contains`, `intersects`, `expand`, `forEachBlock` and a
`world;x1,y1,z1;x2,y2,z2` text form for configs. `RegionIndex<T>` answers "which regions is this
location in" without scanning every region: regions are bucketed by chunk, and very large ones
(over 1024 chunks) sit in a short list of their own. Reads are lock-free and allocation-free, so
`PlayerMoveEvent` can call it on every move.

```java
RegionIndex<Arena> arenas = new RegionIndex<>();
arenas.add(Cuboid.parse(config.getString("arena.area")), arena);

Arena here = arenas.first(event.getTo());
```

## WorldGuard and Bedrock

`WorldGuardHook` answers harmless defaults when WorldGuard is not installed, so no checks are needed
around it. Compile against nixLib only, WorldGuard itself is not required.

```java
@Override
public void onLoad() {
    WorldGuardHook.registerFlag("allow-homes", true);
}

if (!WorldGuardHook.canBuild(player, block.getLocation())) { ... }
if (WorldGuardHook.inRegion(player.getLocation(), "spawn")) { ... }
Boolean homes = WorldGuardHook.flag(player.getLocation(), player, "allow-homes");
```

`hasRegions(world, chunkX, chunkZ)` is a cheap way to skip players in the wild,
`canPvp(attacker, victim)` follows WorldGuard's own rules, `bounds(world, id)` returns a `Cuboid` and
`flag` is `null` when the flag is unknown or not set. `BedrockPlayers.isBedrock(player)` recognises
Bedrock players through Floodgate or Geyser.

## Commands

`CommandSpec` builds a command tree for `NixCommand`. Arguments can be typed:
they are parsed before the action runs, tab completion comes from the type, and
a bad value answers with the reason and a generated usage line.

```java
CommandSpec spec = CommandSpec.builder("eco")
        .sub(CommandSpec.sub("give")
                .arg("target", Args.player())
                .arg("amount", Args.integer(1, 10_000))
                .optional("reason", Args.greedyString(), "none")
                .action(ctx -> {
                    Player target = ctx.get("target");
                    int amount = ctx.get("amount");
                    economy.deposit(target, amount, ctx.get("reason"));
                }))
        .build();
```

`/eco give Steve abc` answers `Not a whole number: abc` and
`Usage: /eco give <target> <amount> [reason...]`. Swap the reply with
`onInvalidArgument((ctx, problem) -> ...)`. `Args` has `player`,
`offlinePlayer`, `integer`, `decimal`, `bool`, `word`, `greedyString`, `choice`,
`enumValue`, `world`, `material` and `duration`; anything else is an
`ArgumentType` that throws `ArgumentException`.

`CommandRegistrar.register(this, spec)` puts it on the server. On Paper 1.20.6 and newer, commands
registered in `onEnable` become Brigadier commands: the client knows the subcommands, marks a wrong
number red while the player types and hides what they have no permission for. Your actions, replies
and tab completion stay the same. Older servers, Spigot and commands registered later use the command
map. Override `ArgumentType.syntax()` to tell the client more about your own types.

A command works right after `register`, and players who are online get it in tab completion a tick
later. When two plugins want the same label or alias, the first one keeps it and the other stays
reachable as `/plugin:label`. Call `CommandRegistrar.unregister(this, spec)` in `onDisable` if your
plugin can be unloaded while the server runs.

## Chat prompts

Ask a player to type something in chat. The answer never reaches public chat,
invalid input shows the error and waits again, and the prompt ends on timeout,
quit or a cancel word.

```java
ChatPrompt.ask(player)
        .message(Component.text("How many coins? Type 'cancel' to stop."))
        .parse(Integer::parseInt, Component.text("That is not a number."))
        .maxAttempts(3)
        .timeout(Duration.ofSeconds(30))
        .onCancel(reason -> player.sendMessage(Component.text("Stopped: " + reason)))
        .then(amount -> shop.buy(player, amount));
```

`then` and `onCancel` run on the player's own thread. A new prompt for the same
player closes the old one with `REPLACED`.

## Custom items

Register an item once and its handlers follow every copy of it. The id lives in
the item's persistent data, so renamed or re-lored copies still work.

```java
CustomItems.register(CustomItem.builder("magic_wand")
        .item(() -> ItemBuilder.of(Material.BLAZE_ROD).name("&dMagic wand").build())
        .onRightClick(ctx -> ctx.player().launchProjectile(SmallFireball.class))
        .cooldown(Duration.ofSeconds(3), ctx -> ctx.player().sendActionBar(Component.text("Recharging")))
        .undroppable()
        .build());

CustomItems.give(player, "magic_wand", 1);
```

There are also `onLeftClick`, `onConsume`, `onAttack` and `onBreakBlock`; call
`ctx.cancel()` to cancel the underlying event. `CustomItems.of(stack)` returns
the registered item or `null`.

## Player snapshots

`PlayerSnapshot` captures inventory, the item on the cursor, ender chest, experience,
health, food, effects, game mode, flight and location, and puts them back later. It is
meant for arenas and minigames that take players' things away for a while.

```java
PlayerSnapshot before = PlayerSnapshot.capture(player);
PlayerSnapshot.reset(player);
// ... the match ...
before.restore(player);
before.restore(player, EnumSet.of(PlayerSnapshot.Part.INVENTORY, PlayerSnapshot.Part.HEALTH));
```

`restore` moves itself to the player's thread when needed and teleports with
`teleportAsync`. `encode()` / `PlayerSnapshot.decode(bytes)` turn a snapshot
into bytes for a database row, so a crash in the middle of a match does not
eat anyone's inventory.

## Proxy messaging

`ProxyMessenger` talks to BungeeCord or Velocity over the `BungeeCord` channel
without extra dependencies.

```java
ProxyMessenger proxy = ProxyMessenger.register(this);

proxy.connect(player, "lobby");
proxy.forward("ALL", "homes:sync", payload);
Subscription sub = proxy.listen("homes:sync", bytes -> applySync(bytes));
proxy.playerCount("lobby").thenAccept(count -> ...);
```

Plugin messages need an online player to travel through. When nobody is
online, outgoing messages wait in a queue of up to 100 and go out a tick after
someone joins. Queries time out after five seconds. A message that travels through a
player who leaves in the same tick is lost.

## YAML menus

`MenuRegistry` builds inventories from config files, with view and click requirements, priorities
per slot, actions and live refresh.

```yaml
title: "&8Shop for {player}"
rows: 3
update-interval: 20
open-actions: ["[sound] UI_BUTTON_CLICK"]
items:
  vip:
    material: DIAMOND
    slot: 13
    priority: 1
    view-requirement: ["[permission] shop.vip"]
  normal:
    material: STONE
    slot: 13
    priority: 5
  buy:
    material: EMERALD
    slot: 22
    lore: ["&7Price: %shop:price%"]
    update: true
    click-requirement:
      requirements:
        money: {type: money, amount: 500, take: true}
        level: {type: expression, expression: "%stats:level% * 2 >= 20"}
      deny-actions: ["[message] &cYou can't afford that."]
    actions: ["[console] give {player} diamond 1", "[refresh]"]
```

```java
MenuRegistry menus = MenuRegistry.create(this);
menus.placeholders((player, text) -> placeholders.apply(player, text));
menus.loadFolderAsync(getDataFolder().toPath().resolve("menus"));
menus.open(player, "shop");
```

Requirement types are `permission`, `money`, `item`, `exp`, `level`, `placeholder`, `expression`
and `itemmatch`; prefix any of them with `!` to negate, register your own through
`menus.requirements().register(...)`. `[openguimenu] other` switches menus, `[refresh]` redraws.
`provider(name, player -> rows)` fills paged content from code.

`Expression.compile("%level% * 1.5 + max(2, %prestige%)")` is the evaluator behind `expression`.
It compiles once and evaluates without allocating; use it on its own for config formulas.
`ItemMatcher` reads rules like `material`, `name-contains`, `lore-contains`, `model-data`,
`custom-item` and `enchant` from config and can `count`, `has` and `take` from inventories.

## Records, leaderboards and timers

```java
record Home(String owner, String name, String world, double x, double y, double z) {}

RecordTable<Home> homes = RecordTable.of(db, "homes", Home.class, "owner", "name");
homes.createAsync();
homes.saveAsync(new Home(id, "base", "world", 10, 64, -3));
homes.whereAsync("owner = ?", id).thenAccept(list -> ...);
```

`RecordTable` maps record components to columns, upserts per dialect and has a sync and async
version of every call. Writes to the same row are stored in the order you made them.

`Leaderboard.builder("kills").source(() -> loadTop()).limit(100).refreshEvery(Duration.ofMinutes(1))`
refreshes off-thread and answers `top(n)`, `at(rank)` and `rankOf(id)` from memory.

`PersistentTimers.create(db, "timers")` stores jobs in a table, so a "unban in 7 days" or "crate
restock at 18:00" survives restarts. Register `handler(type, job -> ...)`, then `schedule(type,
payload, delay)`; due jobs run on start and on every poll.

`NameCache` resolves names and UUIDs from online players, memory, an optional table and the Mojang
API (rate limited, off by default for offline-mode servers).

## Redis messaging

`RedisMessenger.builder("myplugin").address("127.0.0.1", 6379).connect()` gives pub/sub across
servers without a player online. Your own messages are filtered out unless you ask for them, and the
connection comes back by itself after a drop. Jedis is `compileOnly`, so shade Jedis 8
yourself. With `ssl(true)` the certificate has to match the host you connect to. `connect()` returns at
once and never waits for Redis.

`RedisChannel` is the plain form: one exact channel, your message unchanged, for talking to other
software or older versions of your plugin.

```java
RedisChannel alerts = RedisChannel.builder("myplugin:alerts")
        .address("127.0.0.1", 6379)
        .maxReceivedPerSecond(50)
        .onMessage(this::receive)
        .connect();

alerts.publish(json);   // queued, false when the queue is full
```

Without `onMessage` it only sends. Messages arrive on the Redis thread.

## Animations, pages and particles

- `TextAnimation` - `frames`, `typewriter`, `blink`, `gradientScroll`, `rainbow`. Frames are built
  once, `frame(tick)` is a binary search with no allocation. Feed it to a sidebar title or boss bar.
- `ChatPaginator.builder("/warps {page}")` - clickable `<<` / `>>` pages for long lists.
- `ParticleShape` - `line`, `circle`, `sphere`, `helix`, `cuboidEdges`, precomputed points that
  can be rotated, scaled and shown to one player or a whole world.

## Forms and confirmations

- `SignPrompt.ask(player).line(1, "Amount").then(lines -> ...)` - virtual sign on Paper, chat
  fallback everywhere else.
- `DialogForm` - Paper's dialog screens (1.21.6+) with text, number and toggle inputs, falling back
  to chained chat questions on older servers.
- `ConfirmGui.builder().question(item, 13).onConfirm(...).onDeny(...).open(player)` - yes/no menu,
  closing counts as no unless you say otherwise.
- `ConfirmMenu.from(section, actions, text)` - the same menu from config, with `title`, `rows`,
  `question`, `confirm`, `cancel` and `filler`. Buttons run their `actions`; `[confirm]` and
  `[cancel]` give the answer.

## Region events and placed blocks

`RegionWatcher.watch(index).onEnter(...).onLeave(...).canEnter(gate).start()` fires enter and leave
for a `RegionIndex`, and a gate can push players back. Moves inside the same block cost a few
nanoseconds and nothing is allocated. Gates run at `HIGH`, enter and leave at `MONITOR` with the final
target. Riding a vehicle or another player does not pass the gates.

`PlacedBlocks.track(plugin).only(type -> ores.contains(type)).start()` remembers player-placed blocks
in chunk data, following pistons, explosions, burning and flowing liquids, so `isPlaced(block)` keeps
ore and crop farms honest across restarts. Ask it below `MONITOR` in a `BlockBreakEvent`, the mark is
gone after that.

## Tools

- `UpdateChecker.github("MyPlugin", version, "me/myplugin")` (also `modrinth`, `spigot`) checks in
  the background and tells admins on join.
- `DiscordWebhook.builder(url).build().send(message)` - queued, retries on 429, 5xx and network
  errors, embeds. `batching(true)` joins waiting messages into one.
- `WebhookDispatcher` - the queue behind it for several webhooks at once, with the route's url and
  layout looked up when a message is sent, so a config reload applies to what is already waiting.
- `LogThrottle` - logs the same problem at most once per interval.
- `Profiler` - `time("save", () -> ...)`, then `report()` with calls, average, p95, p99 and max,
  or `print(sender, 10)`.
- `FileLog.builder(folder, "trades")` - daily files, gzipped and pruned after `keepDays`.
- `DebugLog.create(logger).categories(config.debug)` - `debug("menus", () -> expensive())` costs
  nothing while the category is off; admins can `watch` a category in chat.
- `ExpiringCache.builder().expireAfterAccess(Duration.ofMinutes(5)).maxSize(1000).build()`. `compute`
  updates a value atomically, `expireAfterWrite` changes the lifetime after a config reload.

## Command extras

`CommandSpec` subcommands and the root take `.cooldown(duration)` and `.confirm(window)`, with
`cooldownBypass(permission)` and your own messages. `autoHelp()` adds a paged, permission filtered
help listing whose lines suggest the command on click. `Args` adds `players()` (`@a`, `@p`, `@r`,
`@s`, `*`, comma lists), `coordinate(Axis.X)` with `~`, `item()`, `customItem()`, `enchantment()`,
`sound()` and `uuid()`.

## Performance

Three layers of tests keep the library cheap:

```bash
./gradlew :benchmarks:jmh          # micro benchmarks, ns/op and bytes/op
./gradlew :core:perfTest           # 200 simulated players, fails above 0.5 ms/tick
bash perf/run.sh on 100            # real Paper server with 100 bot clients
```

The simulated test runs sidebars with an animated title and placeholder lines, a region watcher
with 50 regions, an item with charges and refreshing YAML menus for 200 players and measures
0.11 ms of library time per tick. On a real Paper 1.21.11 server with 100 walking, clicking bots,
the library and the test plugin account for about 1.8% of server thread time, most of it Paper
turning sidebar titles into packets.

## Other bits

- `ColorUtils` - Adventure-only. `parse("&aHi &#ff0000there")` and
  `miniMessage("<gradient:red:gold>nixLib</gradient>")` both return a
  `Component`. Repeated mixed legacy/MiniMessage translations use a bounded
  component cache. No `ChatColor` anywhere.
- `EventBus` - small internal bus for plugin-local events, with `@Subscribe`
  reflection registration. Not a replacement for Bukkit events, just
  convenient for game logic.
- `PlaceholderRegistry` + `PlaceholderApiBridge` - register placeholders once,
  expose them through PlaceholderAPI only if the plugin is installed.
  `registerPrefix("level_", ...)` answers a whole family such as `%level_mining%`.
- `SoundUtils` / `ParticleUtils` - read names from configs. Old and new spellings work on every version.
- `LocationSerializer` / `ItemStackSerializer` (Base64) / `BlockDataSerializer`
  for stashing things in SQL columns or PDC values.
- `ItemArrayCodec` - compact binary form for whole inventories. Only filled
  slots are written, each as Paper's NBT bytes with the data version, so items
  upgrade on load. Stacks above 99 keep their amount. `snapshot(contents)`
  copies an inventory on the server thread, `encode` can then run on any
  thread. `checksum(bytes)` lets you skip writes when nothing changed.
- `TaskQueue` - one named worker thread that runs tasks in submit order.
  `execute` logs failures, `submit`/`supply` hand them back through the future,
  `close(timeout)` drains what is queued.
- `Cooldown<K>` - per-key cooldowns, `tryAcquire(key, duration)` is atomic.
- `InventoryUtils.giveOrDrop(player, items)` - fills the inventory, drops
  the rest at the player's feet and returns how many stacks landed there.
  The stacks you pass in stay unchanged.
- `PdcKey<T>` - typed persistent data keys. Build them once as constants
  (`PdcKey.uuid(plugin, "owner")`, `string`, `integer`, `bool`, `enumKey`, or
  `of(key, type)`) and read or write items, entities and chunks with
  `get`/`set`/`has`/`remove`. A value stored under another type reads as missing.
- `VaultEconomy` (core) - `balance`, `has`, `withdraw`, `deposit`, `format`
  through Vault. Without Vault or an economy plugin every call returns a
  harmless default, and a provider that registers late is picked up.
- `Scheduler.runForTimer(entity, task, retired, delay, period)` - entity timer
  that tells you when the entity is gone.
- `CommandSpec.builder(...).arg(...)` - tab suggestions for arguments of the
  root command itself, next to the subcommand names.
- `Events.listen(PlayerMoveEvent.class)` - Bukkit listeners as lambdas, with
  `filter`, `priority`, `ignoreCancelled`, `expireAfter(duration)` and
  `expireAfterCalls(n)`. `handler(...)` returns a `Subscription` to close.
- `TimeUtils` - `parse("1d 2h30m")` to a `Duration`, `format(duration)` to
  `1d 2h 30m` with your own unit labels if you like, `formatClock` for
  `01:02:30` and `toTicks` for the scheduler.

## Upgrading from 2.2

- `InventoryUtils.giveOrDrop` and `addOrDrop` no longer shrink the stacks you pass in. Use the returned
  number of dropped stacks instead of reading the leftovers.
- A menu opened or closed inside `onOpen`, `onClose` or an anvil handler shows one tick later.
- Items in input slots go back to the player when the plugin is disabled and drop when the player dies.
  Close handlers do not run on disable.
- `glow: true` in an item config uses the glint override on 1.20.5+ instead of a hidden enchantment.
  `item-model`, `tooltip-style` and `hide-tooltip` used to be ignored on some versions and now apply.
- A menu fails to load when a requirement stands outside `requirements:`. It used to be skipped.
- A `String` option gives you numbers the way the owner wrote them: `1.20` stays `1.20`.
- `ConfigFile.save` throws when a file with secrets was edited since it was loaded. Any other file is
  copied to `config.old.bak` before an owner's edit is overwritten.
- `PlayerDataStore.bind` also loads players who are already online, and `close` returns `false` when a
  value could not be saved.
- `PlayerSnapshot` also stores the item on the cursor. Remove your own code for it, or the item
  doubles. `restore` from another thread fails when the player has left.
- `RecordTable` skips an async write that is older than the stored one. After `close` its async methods
  return a failed future instead of throwing. New tables on MySQL and MariaDB use `MEDIUMTEXT` and
  `MEDIUMBLOB`; existing ones keep their 64 KB columns until you alter them.
- `JdbcDatabase.build()` throws a `DatabaseException` when the database cannot be reached.
- `PersistentTimers.stop()` puts jobs that have not started back into the table.
- `Futures.onGlobal`, `onRegion` and `onEntity` fail when the plugin is disabled. They used to stay open.
- The executors of `Scheduler` throw `RejectedExecutionException` when the plugin is disabled or the
  entity is gone.
- `NixLib.shutdown()` also removes sidebars, timed bars and shared boss bars.
- A command label or alias that two plugins want goes to the one that registered it first, as in 1.x.
  The log says `was already taken` for the other one.
- A restricted subcommand without `onPermissionDenied` answers nothing, and restricted names no longer
  show up in tab completion or `/help`.
- `cooldown` and `confirm` of a root command also apply when the player types extra words.
- `NixCommand.execute` and `tabComplete` wrap what your code throws in a `CommandException`.
- `RegionWatcher` fires enter and leave at `MONITOR` instead of `HIGH`. Gates stay at `HIGH`.

## Upgrading from 2.0

- On Paper 1.20.6+ a command answers players who lack its own permission like an unknown command. Set
  `onPermissionDenied` to show your message instead. The command stays hidden from tab completion and
  `/help`.
- `NixLib.bootstrap(this)` uses virtual threads on Java 21+. Pass a thread count to keep the pool.
- `PlayerDataStore.modify` also returns `false` after another server took the data over. That only
  happens with `lock`.
- Rows of a menu's `content` section are rendered when their page is shown, so their placeholders are
  read at that moment instead of when the menu opens.
- `ItemBuilder` writes its changes to the item in `build()` or `cloneStack()`.

## Upgrading from 1.x

- `@Subscribe(ignoreCancelled = true)` and `EventBus.on(type, priority, ignoreCancelled, handler)`
  are now `receiveCancelled`; the meaning is unchanged, the old name said the opposite of what it did.
- `EventBus.on` and `subscribeAll` return a `Subscription` instead of the bus. Handlers registered
  for a supertype or interface now receive subclass events, run in priority order, and one handler
  throwing no longer stops the rest.
- `NbtUtils` is gone, use `PdcKey`.
- `Warnings` moved from `menu` to `utils`.
- `Gui.title()` returns a `Component`.
- Custom `Scheduler` implementations need `runFor(entity, task, retired)` and
  `runForTimer(entity, task, retired, delay, period)`.
- Database `*Async` calls run on the database's own workers instead of the common pool.
- Blocking IO on the server thread logs a warning; see `ThreadGuard`.
- `Hud.actionBar` takes an optional priority, a lower priority message no longer overwrites a
  higher one that is still showing.

## Building from source

```bash
./gradlew clean test       # full test suite
./gradlew build            # produces api/core/folia jars
```

Toolchain Java 21 or newer, output bytecode `--release 17`.

## License

See [LICENSE](LICENSE). Personal and public plugins are fine, modifications
and forks are fine. Selling the library or redistributing paid copies is not.
Credits stay.
