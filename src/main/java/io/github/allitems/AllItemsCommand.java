package io.github.allitems;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** /allitems (aliases /ai, /aic). */
public final class AllItemsCommand implements BasicCommand {

    private static final List<String> USER_SUBS = List.of("help", "info", "next", "list", "seed");
    private static final List<String> ADMIN_SUBS = List.of("start", "pause", "resume", "skip", "reset", "mode", "reload");
    private static final String ADMIN = "allitems.admin";

    private final AllItemsPlugin plugin;

    public AllItemsCommand(AllItemsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String permission() {
        return "allitems.use";
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        Messages messages = plugin.messages();
        ChallengeManager manager = plugin.manager();
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);

        if (ADMIN_SUBS.contains(sub) && !sender.hasPermission(ADMIN)) {
            messages.send(sender, "no-permission");
            return;
        }

        switch (sub) {
            case "start" -> manager.start(sender);
            case "pause", "stop" -> manager.pause(sender);
            case "resume", "continue" -> manager.resume(sender);
            case "reset" -> {
                Long seed = null;
                if (args.length > 1) {
                    seed = parseSeed(args[1]);
                }
                manager.reset(seed);
            }
            case "skip" -> skip(sender, args);
            case "mode" -> {
                ChallengeManager.Mode mode = args.length > 1 ? ChallengeManager.Mode.parse(args[1]) : null;
                if (mode == null) {
                    messages.send(sender, "mode-invalid");
                } else {
                    manager.setMode(mode);
                }
            }
            case "reload" -> {
                plugin.reloadAll();
                messages.send(sender, "reloaded", Placeholder.unparsed("total", String.valueOf(manager.poolSize())));
            }
            case "seed" -> messages.send(sender, "seed", Placeholder.unparsed("seed", String.valueOf(manager.seed())));
            case "next", "queue" -> next(sender, args);
            case "list", "gui", "items" -> list(sender, args);
            case "info", "progress", "status" -> info(sender, args);
            default -> messages.list("help").forEach(sender::sendMessage);
        }
    }

    private void skip(CommandSender sender, String[] args) {
        ChallengeManager manager = plugin.manager();
        Messages messages = plugin.messages();
        if (!manager.isStarted()) {
            messages.send(sender, "not-started");
            return;
        }
        if (manager.mode() == ChallengeManager.Mode.SHARED) {
            if (!manager.skip(manager.progressByName(""), null)) {
                messages.send(sender, "already-complete");
            }
            return;
        }
        Player target;
        if (args.length > 1) {
            target = plugin.getServer().getPlayerExact(args[1]);
            if (target == null) {
                messages.send(sender, "player-not-found", Placeholder.unparsed("player", args[1]));
                return;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            messages.send(sender, "player-only");
            return;
        }
        if (!manager.skip(manager.progressFor(target), target)) {
            messages.send(sender, "already-complete");
        }
    }

    private Progress resolveProgress(CommandSender sender, String[] args, int nameIndex) {
        ChallengeManager manager = plugin.manager();
        if (manager.mode() == ChallengeManager.Mode.SHARED) {
            return manager.progressByName("");
        }
        if (args.length > nameIndex) {
            Progress progress = manager.progressByName(args[nameIndex]);
            if (progress == null) {
                plugin.messages().send(sender, "player-not-found", Placeholder.unparsed("player", args[nameIndex]));
            }
            return progress;
        }
        if (sender instanceof Player player) {
            return manager.progressFor(player);
        }
        plugin.messages().send(sender, "player-only");
        return null;
    }

    private void info(CommandSender sender, String[] args) {
        ChallengeManager manager = plugin.manager();
        Messages messages = plugin.messages();
        Progress progress = resolveProgress(sender, args, 1);
        if (progress == null) {
            return;
        }
        String statusKey = switch (manager.status()) {
            case RUNNING -> "status-running";
            case PAUSED -> "status-paused";
            case NOT_STARTED -> "status-not-started";
            case COMPLETE -> "status-complete";
        };
        sender.sendMessage(messages.get("info-header"));
        sender.sendMessage(messages.get("info-status",
                Placeholder.component("status", messages.get(statusKey)),
                Placeholder.unparsed("mode", manager.mode().id())));
        sender.sendMessage(messages.get("info-progress",
                Placeholder.unparsed("done", String.valueOf(progress.collectedCount())),
                Placeholder.unparsed("total", String.valueOf(progress.total())),
                Placeholder.unparsed("percent", ChallengeManager.percent(progress)),
                Placeholder.unparsed("skipped", String.valueOf(progress.skipped().size()))));
        Material current = progress.current();
        if (current != null) {
            sender.sendMessage(messages.get("info-target", ChallengeManager.item(current)));
        }
        sender.sendMessage(messages.get("info-time",
                Placeholder.unparsed("time", ChallengeManager.formatTime(manager.elapsedMs())),
                Placeholder.unparsed("seed", String.valueOf(manager.seed()))));
    }

    private void next(CommandSender sender, String[] args) {
        Messages messages = plugin.messages();
        Progress progress = resolveProgress(sender, args, 1);
        if (progress == null) {
            return;
        }
        int count = Math.max(1, plugin.getConfig().getInt("queue-preview", 5));
        List<Material> upcoming = progress.upcoming(count);
        if (upcoming.isEmpty()) {
            messages.send(sender, "queue-empty");
            return;
        }
        sender.sendMessage(messages.prefixed("queue-header", Placeholder.unparsed("count", String.valueOf(upcoming.size()))));
        int position = 1;
        for (Material material : upcoming) {
            sender.sendMessage(messages.get("queue-entry",
                    Placeholder.unparsed("position", String.valueOf(position++)),
                    ChallengeManager.item(material)));
        }
    }

    private void list(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.messages().send(sender, "player-only");
            return;
        }
        boolean collected = args.length > 1 && switch (args[1].toLowerCase(Locale.ROOT)) {
            case "collected", "found", "done", "gesammelt" -> true;
            default -> false;
        };
        Progress progress = resolveProgress(sender, args, 2);
        if (progress != null) {
            ItemListGui.open(player, plugin.messages(), progress, collected, 0);
        }
    }

    private Long parseSeed(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return (long) raw.hashCode();
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        List<String> options = new ArrayList<>();
        if (args.length <= 1) {
            options.addAll(USER_SUBS);
            if (sender.hasPermission(ADMIN)) {
                options.addAll(ADMIN_SUBS);
            }
        } else {
            String sub = args[0].toLowerCase(Locale.ROOT);
            boolean individual = plugin.manager().mode() == ChallengeManager.Mode.INDIVIDUAL;
            if (args.length == 2) {
                switch (sub) {
                    case "mode" -> options.addAll(List.of("shared", "individual"));
                    case "list" -> options.addAll(List.of("missing", "collected"));
                    case "skip", "info", "next" -> {
                        if (individual) {
                            plugin.getServer().getOnlinePlayers().forEach(p -> options.add(p.getName()));
                        }
                    }
                    default -> {
                    }
                }
            } else if (args.length == 3 && sub.equals("list") && individual) {
                options.addAll(plugin.manager().knownPlayerNames());
            }
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).distinct().toList();
    }
}
