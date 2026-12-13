package iskra;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.block.BlockState;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.block.Block;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.AllayEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

public class IskraMod implements ModInitializer {
    private int ticks;
    private final Properties data = new Properties();
    private Path file;
    private final Map<String, Integer> cooldown = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            file = server.getSavePath(WorldSavePath.ROOT).resolve("iskra.properties");
            data.clear();
            cooldown.clear();
            ticks = 0;
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file)) { data.load(r); }
                catch (IOException e) { e.printStackTrace(); }
            } else {
                data.setProperty("model", "qwen2.5:3b");
                save();
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
            dispatcher.register(CommandManager.literal("iskra").executes(ctx -> {
                summon(ctx.getSource().getPlayerOrThrow());
                return 1;
            })));

        // Раз в секунду подтягиваем Искорку к игроку
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (++ticks % 20 != 0) return;
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                for (AllayEntity a : mine(p.getServerWorld(), p)) {
                    if (!a.isAiDisabled() && a.squaredDistanceTo(p) > 64)
                        a.requestTeleport(p.getX(), p.getY() + 1, p.getZ());
                    p.getServerWorld().spawnParticles(ParticleTypes.END_ROD,
                        a.getX(), a.getY() + 0.3, a.getZ(), 2, 0.2, 0.2, 0.2, 0.01);
                    care(p);
                }
            }
        });

        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String text = message.getContent().getString().toLowerCase();
            if (!text.startsWith("искра")) return;
            MinecraftServer server = sender.getServer();
            server.execute(() -> handle(sender, text));
        });
    }

    private static String tag(ServerPlayerEntity p) {
        return "iskra_" + p.getUuidAsString();
    }

    private static void say(ServerPlayerEntity p, String s) {
        p.sendMessage(Text.literal("§e[Искорка]§r " + s));
    }

    private static void summon(ServerPlayerEntity p) {
        // Убираем старую, чтобы не было двух
        for (ServerWorld w : p.getServer().getWorlds()) {
            w.getEntitiesByType(EntityType.ALLAY, e -> e.getCommandTags().contains(tag(p)))
                .forEach(AllayEntity::discard);
        }
        ServerWorld world = p.getServerWorld();
        AllayEntity a = EntityType.ALLAY.create(world);
        if (a == null) return;
        a.refreshPositionAndAngles(p.getX(), p.getY() + 1, p.getZ(), p.getYaw(), 0);
        a.setCustomName(Text.literal("Искорка"));
        a.setCustomNameVisible(true);
        a.setInvulnerable(true);
        a.setPersistent();
        a.addCommandTag(tag(p));
        world.spawnEntity(a);
        say(p, "Привет! Я рядом. Напиши «искра помощь».");
    }

    private static List<? extends AllayEntity> mine(ServerWorld w, ServerPlayerEntity p) {
        return w.getEntitiesByType(EntityType.ALLAY, e -> e.getCommandTags().contains(tag(p)));
    }

    private void save() {
        try (Writer w = Files.newBufferedWriter(file)) { data.store(w, "Iskra"); }
        catch (IOException e) { e.printStackTrace(); }
    }

    private boolean ready(String key, int seconds) {
        if (cooldown.getOrDefault(key, 0) > ticks) return false;
        cooldown.put(key, ticks + seconds * 20);
        return true;
    }

    // Сама предупреждает об опасности и лечит
    private void care(ServerPlayerEntity p) {
        if (p.isCreative() || p.isSpectator() || !p.isAlive()) return;
        if (p.getHealth() <= 8 && ready(p.getUuidAsString() + "heal", 90)) {
            p.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 200, 0));
            say(p, "Держись, я немного подлечу!");
        }
        boolean danger = !p.getServerWorld().getEntitiesByClass(HostileEntity.class,
            p.getBoundingBox().expand(10), e -> e.isAlive() && p.canSee(e)).isEmpty();
        if (danger && ready(p.getUuidAsString() + "mob", 30)) say(p, "Осторожно, рядом враждебный моб!");
    }

    private void findOre(ServerPlayerEntity p, TagKey<Block> ore, String name) {
        ServerWorld w = p.getServerWorld();
        BlockPos from = p.getBlockPos(), best = null;
        for (BlockPos bp : BlockPos.iterate(from.add(-16, -16, -16), from.add(16, 16, 16))) {
            BlockState state = w.getBlockState(bp);
            if (state.isIn(ore) && (best == null || bp.getSquaredDistance(from) < best.getSquaredDistance(from)))
                best = bp.toImmutable();
        }
        if (best == null) say(p, "Поблизости " + name + " не вижу.");
        else say(p, "Нашла " + name + ": X " + best.getX() + ", Y " + best.getY() + ", Z " + best.getZ());
    }

    private void handle(ServerPlayerEntity p, String t) {
        String home = p.getUuidAsString() + ".home";
        String dim = p.getServerWorld().getRegistryKey().getValue().toString();
        if (t.contains("помощь")) say(p, "Команды: стой, за мной, алмазы, железо, золото, уголь, свет, запомни дом, где дом, где я. Остальное: просто болтай.");
        else if (t.contains("стой")) { mine(p.getServerWorld(), p).forEach(a -> a.setAiDisabled(true)); say(p, "Жду здесь."); }
        else if (t.contains("за мной")) { mine(p.getServerWorld(), p).forEach(a -> a.setAiDisabled(false)); say(p, "Лечу!"); }
        else if (t.contains("алмаз")) findOre(p, BlockTags.DIAMOND_ORES, "алмазы");
        else if (t.contains("желез")) findOre(p, BlockTags.IRON_ORES, "железо");
        else if (t.contains("золот")) findOre(p, BlockTags.GOLD_ORES, "золото");
        else if (t.contains("уголь")) findOre(p, BlockTags.COAL_ORES, "уголь");
        else if (t.contains("свет")) { p.addStatusEffect(new StatusEffectInstance(StatusEffects.NIGHT_VISION, 20 * 180)); say(p, "Подсветила на три минуты."); }
        else if (t.contains("запомни дом")) {
            data.setProperty(home, p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ() + " (" + dim + ")");
            save();
            say(p, "Запомнила!");
        }
        else if (t.contains("где дом")) say(p, data.getProperty(home, "Дом ещё не запомнен."));
        else if (t.contains("где я")) say(p, "X " + p.getBlockX() + ", Y " + p.getBlockY() + ", Z " + p.getBlockZ());
        else {
            String context = "Игрок " + p.getName().getString() + ", здоровье " + (int) p.getHealth()
                + ", измерение " + dim + (p.getServerWorld().isDay() ? ", день." : ", ночь.");
            MinecraftServer server = p.getServer();
            Brain.ask(p.getUuid(), data.getProperty("model", "qwen2.5:3b"), context, t)
                .whenComplete((answer, error) -> server.execute(() -> say(p, error == null ? answer
                    : "Мой ИИ сейчас не отвечает. Проверь, что Ollama запущена. Команды: искра помощь.")));
        }
    }
}
