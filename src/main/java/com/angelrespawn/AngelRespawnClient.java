package com.angelrespawn;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

import java.util.Random;

public class AngelRespawnClient implements ClientModInitializer {
    private enum Phase { IDLE, FADE, DESCEND, LAND }

    private static Phase phase = Phase.IDLE;
    private static int t = 0;
    private static int groundY = 0;
    private static boolean changedPerspective = false;
    private static Perspective savedPerspective = Perspective.FIRST_PERSON;
    private static boolean nearGroundCue = false;
    private static final Random RNG = new Random();

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(CinematicPayload.ID, (payload, context) -> {
            MinecraftClient mc = context.client();
            switch (payload.phase()) {
                case CinematicPayload.FADE -> startFade();
                case CinematicPayload.DESCEND -> startDescent(mc, payload.groundY());
                case CinematicPayload.LAND -> onLand(mc);
                default -> {
                }
            }
        });

        ClientTickEvents.START_CLIENT_TICK.register(AngelRespawnClient::onStartTick);
        ClientTickEvents.END_CLIENT_TICK.register(AngelRespawnClient::onEndTick);
        HudRenderCallback.EVENT.register(AngelRespawnClient::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset(client));
    }

    // ------------------------------------------------------------ aşamalar

    private static void startFade() {
        phase = Phase.FADE;
        t = 0;
        play(SoundEvents.BLOCK_BEACON_DEACTIVATE, 0.7f, 1.0f);
    }

    private static void startDescent(MinecraftClient mc, int ground) {
        phase = Phase.DESCEND;
        t = 0;
        groundY = ground;
        nearGroundCue = false;
        if (!changedPerspective) {
            savedPerspective = mc.options.getPerspective();
            changedPerspective = true;
        }
        mc.options.setPerspective(Perspective.THIRD_PERSON_BACK); // meleği dışarıdan gör
        play(SoundEvents.BLOCK_BEACON_ACTIVATE, 0.6f, 1.0f);
    }

    private static void onLand(MinecraftClient mc) {
        phase = Phase.LAND;
        t = 0;
        play(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 0.9f);
        play(SoundEvents.ITEM_TOTEM_USE, 1.2f, 0.5f);
        play(SoundEvents.BLOCK_BELL_RESONATE, 0.7f, 1.0f);
        play(SoundEvents.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f);

        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p != null && w != null) {
            w.addParticle(ParticleTypes.FLASH, p.getX(), p.getY() + 1.0, p.getZ(), 0, 0, 0);
            for (int i = 0; i < 48; i++) {
                double a = i * Math.PI * 2 / 48;
                w.addParticle(ParticleTypes.END_ROD, p.getX(), p.getY() + 0.1, p.getZ(),
                        Math.cos(a) * 0.25, 0.03, Math.sin(a) * 0.25);
            }
        }
        mc.inGameHud.setTitleTicks(10, 60, 30);
        mc.inGameHud.setSubtitle(Text.literal("Gökyüzünden geri döndün").formatted(Formatting.YELLOW));
        mc.inGameHud.setTitle(Text.literal("Yeniden Doğdun").formatted(Formatting.GOLD, Formatting.BOLD));
    }

    private static void reset(MinecraftClient mc) {
        restorePerspective(mc);
        phase = Phase.IDLE;
        t = 0;
    }

    private static void restorePerspective(MinecraftClient mc) {
        if (changedPerspective) {
            mc.options.setPerspective(savedPerspective);
            changedPerspective = false;
        }
    }

    // ------------------------------------------------------------ tick

    private static void onStartTick(MinecraftClient mc) {
        if (phase != Phase.DESCEND || mc.player == null || mc.isPaused()) return;
        ClientPlayerEntity p = mc.player;
        double height = p.getY() - groundY;
        // Yükseklik azaldıkça yavaşlayan, yumuşak iniş
        double speed = MathHelper.clamp(0.08 + 0.01 * height, 0.08, 0.5);
        speed *= Math.min(1.0, 0.2 + t / 15.0); // başta yumuşak hızlanma
        p.setVelocity(0, -speed, 0);
        p.fallDistance = 0;
    }

    private static void onEndTick(MinecraftClient mc) {
        if (phase == Phase.IDLE) return;
        if (mc.player == null || mc.world == null) {
            reset(mc);
            return;
        }
        if (mc.isPaused()) return;
        t++;

        switch (phase) {
            case FADE -> {
                if (t > 400) reset(mc); // sunucudan cevap gelmezse takılı kalma
            }
            case DESCEND -> {
                spawnDescentFx(mc);
                if (t % 10 == 0) {
                    play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f + RNG.nextFloat(), 0.6f);
                }
                if (t == 8) play(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 0.7f);
                double height = mc.player.getY() - groundY;
                if (!nearGroundCue && height < 14) {
                    nearGroundCue = true;
                    play(SoundEvents.BLOCK_BEACON_POWER_SELECT, 1.0f, 0.9f);
                }
                if (t > 900) reset(mc);
            }
            case LAND -> {
                if (t == 25) restorePerspective(mc);
                if (t >= 100) reset(mc);
            }
            default -> {
            }
        }
    }

    private static void spawnDescentFx(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        double x = p.getX(), y = p.getY(), z = p.getZ();

        // Halo: başın üstünde dönen ışık halkası
        double spin = t * 0.4;
        for (int i = 0; i < 4; i++) {
            double a = spin + i * Math.PI / 2;
            w.addParticle(ParticleTypes.END_ROD,
                    x + Math.cos(a) * 0.4, y + p.getHeight() + 0.25, z + Math.sin(a) * 0.4, 0, 0, 0);
        }

        // Kanatlar: sırtın arkasında iki yana açılan ışık tüyleri
        double yaw = Math.toRadians(p.getYaw());
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);
        double rx = -Math.cos(yaw), rz = -Math.sin(yaw);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                double s = RNG.nextDouble();
                double out = 0.25 + s * 1.4;
                double up = 1.15 + Math.sin(s * Math.PI * 0.85) * 0.6 - s * 0.2;
                double back = 0.2 + s * 0.3;
                w.addParticle(ParticleTypes.END_ROD,
                        x + rx * side * out - fx * back, y + up, z + rz * side * out - fz * back, 0, 0, 0);
            }
        }

        // Etrafta uçuşan kıvılcımlar
        w.addParticle(ParticleTypes.FIREWORK,
                x + (RNG.nextDouble() - 0.5) * 3, y + RNG.nextDouble() * 3 - 1, z + (RNG.nextDouble() - 0.5) * 3,
                0, -0.05, 0);
    }

    // ------------------------------------------------------------ çizim

    private static void render(DrawContext ctx, RenderTickCounter counter) {
        if (phase == Phase.IDLE) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        int w = ctx.getScaledWindowWidth();
        int h = ctx.getScaledWindowHeight();
        float tf = t + counter.getTickDelta(false);

        float black = 0, bars = 0, rays = 0, white = 0, glow = 0;
        switch (phase) {
            case FADE -> {
                float k = ease(tf / 40f);
                black = k;
                bars = k;
            }
            case DESCEND -> {
                black = 1f - ease((tf - 5f) / 45f);
                bars = 1f;
                float k = ease((tf - 15f) / 40f);
                rays = k;
                glow = k;
                if (mc.player != null) {
                    float height = (float) (mc.player.getY() - groundY);
                    float near = MathHelper.clamp((20f - height) / 20f, 0f, 1f);
                    rays = Math.min(1.4f, rays + near * 0.5f);
                    white = near * near * 0.5f; // yere yaklaşırken parlayan "bloom"
                }
            }
            case LAND -> {
                white = MathHelper.clamp(1f - tf / 45f, 0f, 1f);
                rays = MathHelper.clamp(1f - tf / 80f, 0f, 1f);
                glow = rays;
                bars = 1f - ease((tf - 70f) / 30f);
            }
            default -> {
            }
        }

        if (glow > 0.01f) {
            // Yukarıdan sızan sıcak ışık / yumuşak bloom
            ctx.fillGradient(0, 0, w, (int) (h * 0.75f), argb(glow * 0.55f, 0xFFE7A0), argb(0f, 0xFFE7A0));
            ctx.fill(0, 0, w, h, argb(glow * 0.10f, 0xFFF4D6));
        }
        drawRays(ctx, w, h, tf, rays);
        if (white > 0.01f) ctx.fill(0, 0, w, h, argb(white, 0xFFFFFF));
        if (black > 0.01f) ctx.fill(0, 0, w, h, argb(black, 0x000000));

        if (bars > 0.01f) {
            int bh = (int) (h * 0.12f * bars);
            ctx.fill(0, 0, w, bh, 0xFF000000);
            ctx.fill(0, h - bh, w, h, 0xFF000000);
        }
    }

    /** Gökyüzünden sallanan tanrı ışınları (god rays). */
    private static void drawRays(DrawContext ctx, int w, int h, float time, float intensity) {
        if (intensity < 0.02f) return;
        MatrixStack m = ctx.getMatrices();
        int beams = 15;
        int len = (int) (h * 1.8f);
        for (int i = 0; i < beams; i++) {
            float spread = -70f + i * (140f / (beams - 1));
            float angle = spread + MathHelper.sin(time * 0.035f + i * 1.7f) * 7f;
            float pulse = 0.55f + 0.45f * MathHelper.sin(time * 0.06f + i * 0.93f);
            float width = 6f + 14f * (0.5f + 0.5f * MathHelper.sin(i * 2.3f));

            m.push();
            m.translate(w / 2f, -h * 0.15f, 0f);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(angle));
            int soft = (int) (width * 3f);
            ctx.fillGradient(-soft, 0, soft, len,
                    argb(intensity * pulse * 0.10f, 0xFFE9B0), argb(0f, 0xFFE9B0));
            int core = (int) (width / 2f) + 1;
            ctx.fillGradient(-core, 0, core, len,
                    argb(intensity * pulse * 0.30f, 0xFFF6D8), argb(0f, 0xFFF6D8));
            m.pop();
        }
    }

    // ------------------------------------------------------------ yardımcılar

    private static float ease(float x) {
        x = MathHelper.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private static int argb(float a, int rgb) {
        return ((int) (MathHelper.clamp(a, 0f, 1f) * 255f) << 24) | (rgb & 0xFFFFFF);
    }

    private static void play(SoundEvent e, float pitch, float volume) {
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(e, pitch, volume));
    }
}
