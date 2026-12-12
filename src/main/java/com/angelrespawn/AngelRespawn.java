package com.angelrespawn;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

public class AngelRespawn implements ModInitializer {
    public static final String MOD_ID = "angelrespawn";

    // ---- AYARLAR ----
    /** true: envanter korunur (ölünce eşyalar düşmez). false: eşyalar ölüm yerine düşer. */
    public static final boolean KEEP_INVENTORY = true;
    /** true: hardcore dünyalarda normal ölüm olur. */
    public static final boolean DISABLE_IN_HARDCORE = true;
    /** Ekranın kararması için geçen süre (tick, 20 tick = 1 sn). */
    static final int FADE_TICKS = 50;
    /** Zeminin kaç blok üstünden inilecek. */
    static final int SKY_OFFSET = 90;
    /** İnişten sonra kaç tick ölümsüz kalınacak. */
    static final int LAND_HOLD_TICKS = 60;
    static final int MAX_DESCENT_TICKS = 900;

    private static final class Session {
        int phase = CinematicPayload.FADE;
        int ticks = 0;
        int groundY = 0;
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(CinematicPayload.ID, CinematicPayload.CODEC);

        ServerLivingEntityEvents.ALLOW_DEATH.register(AngelRespawn::onAllowDeath);
        ServerTickEvents.END_SERVER_TICK.register(AngelRespawn::onServerTick);

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (SESSIONS.remove(handler.player.getUuid()) != null) {
                handler.player.setInvulnerable(false);
            }
        });
        // Sinematik sırasında oyundan çıkılırsa takılı kalan ölümsüzlüğü temizle.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity p = handler.player;
            if (!SESSIONS.containsKey(p.getUuid()) && p.isInvulnerable() && !p.isCreative() && !p.isSpectator()) {
                p.setInvulnerable(false);
            }
        });
    }

    private static boolean onAllowDeath(LivingEntity entity, DamageSource source, float amount) {
        if (!(entity instanceof ServerPlayerEntity player)) return true;
        MinecraftServer server = player.getServer();
        if (server == null) return true;
        if (DISABLE_IN_HARDCORE && server.isHardcore()) return true;

        if (SESSIONS.containsKey(player.getUuid())) {
            // Sinematik sürerken (ör. void) tekrar ölümcül hasar gelirse sadece iyileştir.
            player.setHealth(player.getMaxHealth());
            return false;
        }
        begin(player);
        return false; // ölümü iptal et -> "Öldün" ekranı hiç gelmez
    }

    private static void begin(ServerPlayerEntity p) {
        if (!KEEP_INVENTORY) {
            p.getInventory().dropAll();
        }
        revive(p);
        p.stopRiding();
        p.setInvulnerable(true);
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, FADE_TICKS + 10, 4, false, false, false));
        SESSIONS.put(p.getUuid(), new Session());
        ServerPlayNetworking.send(p, new CinematicPayload(CinematicPayload.FADE, 0));
    }

    private static void revive(ServerPlayerEntity p) {
        p.setHealth(p.getMaxHealth());
        p.extinguish();
        p.setAir(p.getMaxAir());
        p.getHungerManager().setFoodLevel(20);
        p.getHungerManager().setSaturationLevel(5.0f);
        p.fallDistance = 0;
    }

    private static void onServerTick(MinecraftServer server) {
        if (SESSIONS.isEmpty()) return;
        Iterator<Map.Entry<UUID, Session>> it = SESSIONS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Session> e = it.next();
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            if (tickSession(server, p, e.getValue())) {
                it.remove();
            }
        }
    }

    /** @return true ise oturum bitti. */
    private static boolean tickSession(MinecraftServer server, ServerPlayerEntity p, Session s) {
        s.ticks++;
        switch (s.phase) {
            case CinematicPayload.FADE -> {
                p.setInvulnerable(true);
                if (s.ticks >= FADE_TICKS) {
                    moveToSky(server, p, s);
                }
            }
            case CinematicPayload.DESCEND -> {
                p.setInvulnerable(true);
                p.fallDistance = 0;
                if (p.getHealth() < p.getMaxHealth()) p.setHealth(p.getMaxHealth());

                if (s.ticks % 2 == 0) {
                    p.getServerWorld().spawnParticles(ParticleTypes.END_ROD,
                            p.getX(), p.getY() + 1.0, p.getZ(), 4, 0.4, 0.8, 0.4, 0.02);
                }
                boolean grounded = s.ticks > 25
                        && (p.isOnGround() || p.isTouchingWater() || p.getY() <= s.groundY + 0.6);
                if (grounded || s.ticks > MAX_DESCENT_TICKS) {
                    land(p, s);
                }
            }
            case CinematicPayload.LAND -> {
                if (s.ticks >= LAND_HOLD_TICKS) {
                    p.setInvulnerable(false);
                    return true;
                }
            }
            default -> {
            }
        }
        return false;
    }

    private static void moveToSky(MinecraftServer server, ServerPlayerEntity p, Session s) {
        // Yeniden doğma noktası: yatak/çapa (Overworld'deyse), yoksa dünya spawn'ı.
        ServerWorld world = server.getOverworld();
        BlockPos pos = world.getSpawnPos();
        BlockPos spawn = p.getSpawnPointPosition();
        if (spawn != null) {
            ServerWorld sw = server.getWorld(p.getSpawnPointDimension());
            if (sw != null && sw.getRegistryKey() == World.OVERWORLD) {
                world = sw;
                pos = spawn;
            }
        }

        int ground = world.getTopY(Heightmap.Type.MOTION_BLOCKING, pos.getX(), pos.getZ());
        int sky = Math.min(ground + SKY_OFFSET, world.getTopY() - 4);
        double x = pos.getX() + 0.5;
        double z = pos.getZ() + 0.5;

        p.teleport(world, x, sky, z, p.getYaw(), 20.0f);
        p.setVelocity(Vec3d.ZERO);
        p.clearStatusEffects();
        revive(p);
        p.setInvulnerable(true);

        world.playSound(null, x, sky, z, SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 3.0f, 1.3f);

        s.phase = CinematicPayload.DESCEND;
        s.ticks = 0;
        s.groundY = ground;
        ServerPlayNetworking.send(p, new CinematicPayload(CinematicPayload.DESCEND, ground));
    }

    private static void land(ServerPlayerEntity p, Session s) {
        s.phase = CinematicPayload.LAND;
        s.ticks = 0;
        revive(p);

        ServerWorld w = p.getServerWorld();
        double x = p.getX(), y = p.getY(), z = p.getZ();
        w.spawnParticles(ParticleTypes.END_ROD, x, y + 0.2, z, 80, 0.3, 0.1, 0.3, 0.35);
        w.spawnParticles(ParticleTypes.FIREWORK, x, y + 1.0, z, 30, 0.5, 0.8, 0.5, 0.1);
        w.playSound(null, x, y, z, SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1.5f, 0.8f);

        ServerPlayNetworking.send(p, new CinematicPayload(CinematicPayload.LAND, 0));
    }
}
