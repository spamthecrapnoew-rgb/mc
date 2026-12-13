package perfhud;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PerfHud implements ClientModInitializer {
    static final String[] NAMES = {"FPS", "Monitor Hz", "Frame time", "Average FPS", "1% low",
            "Frame graph", "RAM", "CPU (game)", "Ping", "GPU name", "Resolution",
            "Coordinates", "Direction", "Speed", "Clock"};
    static final boolean[] ON = new boolean[NAMES.length];
    static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("perfhud.txt");

    enum Theme {
        NVIDIA("NVIDIA MODE", 0xFF76B900, 0xC0101010),
        AMD("AMD MODE", 0xFFED1C24, 0xC0200808),
        INTEL("INTEL MODE", 0xFF0099FF, 0xC0081420),
        OTHER("PERF HUD", 0xFFCCCCCC, 0xC0101010);
        final String title; final int accent, back;
        Theme(String t, int a, int b) { title = t; accent = a; back = b; }
    }

    private final float[] frames = new float[600]; // frame times in ms
    private int head, count, hz;
    private long lastFrame, lastSample;
    private float avgFps, lowFps;
    private double cpu = -1, lastX, lastZ, speed;
    private Theme theme;
    private String gpu = "";

    @Override
    public void onInitializeClient() {
        Arrays.fill(ON, true);
        load();
        KeyBinding menu = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "PerfHUD menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyBinding.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menu.wasPressed()) mc.setScreen(new Menu());
            if (mc.player != null) {
                double x = mc.player.getX(), z = mc.player.getZ();
                speed = Math.hypot(x - lastX, z - lastZ) * 20;
                lastX = x; lastZ = z;
            }
        });
        HudElementRegistry.addLast(Identifier.of("perfhud", "hud"), (ctx, tick) -> render(ctx));
    }

    private void detectGpu() {
        String vendor = RenderSystem.getDevice().getVendor();
        gpu = RenderSystem.getDevice().getRenderer();
        String s = (vendor + " " + gpu).toLowerCase();
        if (s.contains("nvidia")) theme = Theme.NVIDIA;
        else if (s.contains("amd") || s.contains("ati technologies") || s.contains("radeon")) theme = Theme.AMD;
        else if (s.contains("intel")) theme = Theme.INTEL;
        else theme = Theme.OTHER;
    }

    /** Refresh rate of the monitor under the middle of the game window. */
    private int refreshRate(MinecraftClient mc) {
        long window = mc.getWindow().getHandle();
        long monitor = GLFW.glfwGetWindowMonitor(window);
        if (monitor == 0) {
            int[] x = new int[1], y = new int[1], w = new int[1], h = new int[1];
            GLFW.glfwGetWindowPos(window, x, y);
            GLFW.glfwGetWindowSize(window, w, h);
            int cx = x[0] + w[0] / 2, cy = y[0] + h[0] / 2;
            monitor = GLFW.glfwGetPrimaryMonitor();
            PointerBuffer all = GLFW.glfwGetMonitors();
            for (int i = 0; all != null && i < all.limit(); i++) {
                int[] mx = new int[1], my = new int[1];
                GLFW.glfwGetMonitorPos(all.get(i), mx, my);
                GLFWVidMode m = GLFW.glfwGetVideoMode(all.get(i));
                if (m != null && cx >= mx[0] && cx < mx[0] + m.width() && cy >= my[0] && cy < my[0] + m.height())
                    monitor = all.get(i);
            }
        }
        GLFWVidMode mode = GLFW.glfwGetVideoMode(monitor);
        return mode == null ? 0 : mode.refreshRate();
    }

    private void sample(MinecraftClient mc) {
        long now = System.nanoTime();
        if (lastFrame != 0 && now - lastFrame < 1_000_000_000L) {
            frames[head] = (now - lastFrame) / 1_000_000f;
            head = (head + 1) % frames.length;
            count = Math.min(count + 1, frames.length);
        }
        lastFrame = now;
        if (now - lastSample < 500_000_000L || count == 0) return;
        lastSample = now;
        float[] sorted = Arrays.copyOf(frames, count);
        Arrays.sort(sorted);
        float sum = 0, worst = 0;
        for (float f : sorted) sum += f;
        int n = Math.max(1, count / 100);
        for (int i = count - n; i < count; i++) worst += sorted[i];
        avgFps = 1000f * count / sum;
        lowFps = 1000f * n / worst;
        hz = refreshRate(mc);
        try {
            cpu = ((com.sun.management.OperatingSystemMXBean)
                    ManagementFactory.getOperatingSystemMXBean()).getProcessCpuLoad();
        } catch (Throwable t) { cpu = -1; }
    }

    private String line(int i, MinecraftClient mc) {
        var p = mc.player;
        Runtime rt = Runtime.getRuntime();
        return switch (i) {
            case 0 -> "FPS: " + mc.getCurrentFps();
            case 1 -> "Monitor: " + hz + " Hz";
            case 2 -> String.format("Frame: %.1f ms", frames[(head + frames.length - 1) % frames.length]);
            case 3 -> String.format("Average: %.0f FPS", avgFps);
            case 4 -> String.format("1%% low: %.0f FPS", lowFps);
            case 6 -> "RAM: " + ((rt.totalMemory() - rt.freeMemory()) >> 20) + " / " + (rt.maxMemory() >> 20) + " MB";
            case 7 -> cpu < 0 ? "CPU: n/a" : String.format("CPU: %.0f%%", cpu * 100);
            case 8 -> {
                var net = mc.getNetworkHandler();
                var e = net == null ? null : net.getPlayerListEntry(p.getUuid());
                yield "Ping: " + (e == null ? 0 : e.getLatency()) + " ms";
            }
            case 9 -> gpu.length() > 34 ? gpu.substring(0, 34) : gpu;
            case 10 -> mc.getWindow().getFramebufferWidth() + "x" + mc.getWindow().getFramebufferHeight();
            case 11 -> String.format("XYZ: %.0f %.0f %.0f", p.getX(), p.getY(), p.getZ());
            case 12 -> "Facing: " + p.getHorizontalFacing().asString();
            case 13 -> String.format("Speed: %.1f b/s", speed);
            case 14 -> LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
            default -> null;
        };
    }

    static final int[][] POS = new int[NAMES.length][]; // null = default spot
    static final int[][] BOX = new int[NAMES.length][4]; // last drawn x, y, w, h

    private void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        if (theme == null) detectGpu();
        sample(mc);
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight(), nextY = 4;
        boolean amd = theme == Theme.AMD;
        for (int k = 0; k <= NAMES.length; k++) {
            int i = k == NAMES.length ? 5 : k; // graph goes last
            if (k == 5) continue;
            if (!ON[i]) { BOX[i][2] = 0; continue; }
            String text = i == 5 ? "" : line(i, mc);
            int w = i == 5 ? 108 : mc.textRenderer.getWidth(text) + 10;
            int h = i == 5 ? 34 : 12;
            // NVIDIA and others start on the left, AMD on the right
            int x = POS[i] != null ? POS[i][0] : amd ? sw - w - 4 : 4;
            int y = POS[i] != null ? POS[i][1] : nextY;
            x = Math.max(0, Math.min(x, sw - w));
            y = Math.max(0, Math.min(y, sh - h));
            nextY += h + 1;
            BOX[i][0] = x; BOX[i][1] = y; BOX[i][2] = w; BOX[i][3] = h;
            ctx.fill(x, y, x + w, y + h, theme.back);
            if (amd) ctx.fill(x, y, x + w, y + 1, theme.accent);
            else ctx.fill(x, y, x + 2, y + h, theme.accent);
            if (i != 5) ctx.drawText(mc.textRenderer, text, x + 6, y + 2, 0xFFFFFFFF, true);
            else for (int b = 0; b < Math.min(count, 100); b++) {
                float ms = frames[(head - Math.min(count, 100) + b + frames.length) % frames.length];
                int bar = Math.max(1, Math.min(30, (int) ms));
                ctx.fill(x + 4 + b, y + 32 - bar, x + 5 + b, y + 32, theme.accent);
            }
        }
    }

    class Menu extends Screen {
        Menu() { super(Text.literal("PerfHUD")); }

        private int left() { return width / 2 - 160; }
        private int top() { return height / 2 - 113; }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            super.render(ctx, mx, my, delta);
            if (theme == null) detectGpu();
            int l = left(), t = top();
            ctx.fill(l, t, l + 320, t + 226, 0xE6121214);
            ctx.fill(l, t, l + 320, t + 2, theme.accent);
            ctx.drawText(textRenderer, "PerfHUD  |  " + theme.title, l + 8, t + 11, theme.accent, true);
            for (int i = 0; i < NAMES.length; i++) {
                int x = l + 6 + (i % 3) * 104, y = t + 28 + (i / 3) * 34;
                boolean hover = inside(mx, my, x, y, 100, 30);
                ctx.fill(x, y, x + 100, y + 30, hover ? 0xFF34343A : 0xFF222226);
                ctx.drawCenteredTextWithShadow(textRenderer, NAMES[i], x + 50, y + 5, 0xFFFFFFFF);
                ctx.fill(x + 4, y + 17, x + 96, y + 28, ON[i] ? theme.accent : 0xFF55555C);
                ctx.drawCenteredTextWithShadow(textRenderer, ON[i] ? "ENABLED" : "DISABLED", x + 50, y + 19, 0xFFFFFFFF);
            }
            ctx.drawCenteredTextWithShadow(textRenderer, "[ Edit HUD layout ]", width / 2, t + 209, 0xFFFFFFFF);
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            double mx = click.x(), my = click.y();
            for (int i = 0; i < NAMES.length; i++) {
                if (inside(mx, my, left() + 6 + (i % 3) * 104, top() + 28 + (i / 3) * 34, 100, 30)) {
                    ON[i] = !ON[i];
                    save();
                    return true;
                }
            }
            if (inside(mx, my, width / 2 - 60, top() + 204, 120, 18)) {
                client.setScreen(new Editor());
                return true;
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean shouldPause() { return false; }
    }

    /** Drag HUD boxes around. Right click a box to reset it. */
    static class Editor extends Screen {
        private int held = -1, dx, dy;
        Editor() { super(Text.literal("Edit HUD")); }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            super.render(ctx, mx, my, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, "Drag to move, right click to reset, Esc to finish",
                    width / 2, height - 60, 0xFFFFFFFF);
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            for (int i = 0; i < NAMES.length; i++) {
                int[] b = BOX[i];
                if (b[2] > 0 && inside(click.x(), click.y(), b[0], b[1], b[2], b[3])) {
                    if (click.button() == 1) { POS[i] = null; save(); }
                    else { held = i; dx = (int) click.x() - b[0]; dy = (int) click.y() - b[1]; }
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean mouseDragged(Click click, double offsetX, double offsetY) {
            if (held < 0) return false;
            POS[held] = new int[]{(int) click.x() - dx, (int) click.y() - dy};
            return true;
        }

        @Override
        public boolean mouseReleased(Click click) {
            held = -1;
            save();
            return true;
        }

        @Override
        public boolean shouldPause() { return false; }
    }

    static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static void load() {
        try {
            List<String> rows = Files.readAllLines(CONFIG);
            for (int i = 0; i < NAMES.length && i < rows.size(); i++) {
                String[] v = rows.get(i).split(" ");
                ON[i] = v[0].equals("1");
                if (v.length == 3) POS[i] = new int[]{Integer.parseInt(v[1]), Integer.parseInt(v[2])};
            }
        } catch (Exception ignored) { }
    }

    static void save() {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < NAMES.length; i++)
            rows.add((ON[i] ? "1" : "0") + (POS[i] == null ? "" : " " + POS[i][0] + " " + POS[i][1]));
        try { Files.write(CONFIG, rows); } catch (Exception ignored) { }
    }
}
