package ru.lastbahmut.client.arrival;

import net.minecraft.client.gui.GuiGraphics;

/** Original logical-pixel artwork. The same tower cut into the cover is pressed into the wax. */
final class StationArt {
    static final int W = 372, H = 237;
    static final int INK = 0xff322f27, FADED = 0xff6c5034, WINE = 0xff862f20, PAPER = 0xfff4e3bb,
            CHALK = 0xfff8ecd5, GOLD = 0xfff1c780, MINT = 0xffbde6bf, SLATE = 0xff253c35;
    private StationArt() {}

    record Layout(int x, int y, float scale) {}

    static Layout layout(int width, int height, int reserved) {
        double limit = Math.min(1.45, width / (W + 12.));
        // A wide window can fit the whole page to the left of the notification column.
        int top = (width - limit * W) / 2 >= 160 ? 0 : reserved;
        float scale = (float)Math.min(limit, Math.max(1, height - top) / (H + 14.));
        int x = Math.round((width - scale * W) / 2);
        int y = Math.max(top, Math.round((height - scale * H) / 2));
        return new Layout(x, y, scale);
    }

    static void page(GuiGraphics g, boolean board) {
        g.fill(-3, 5, W+4, H+5, 0x660d0e08);
        g.fill(0, 0, W, H, 0xff4b2c1f);
        g.fill(2, 2, W-2, H-3, board ? 0xff92603a : 0xff97503b);
        g.fill(5, 4, W-5, H-5, board ? 0xff241810 : 0xffb59562);
        g.fill(6, 6, W-6, H-7, board ? SLATE : PAPER);
        g.fillGradient(6, 6, W-6, H-7, 0x05a87041, 0x255e4321);
        // Fixed fibres, scuffs and knots. No random shimmer between frames.
        int seed = 7241;
        for (int i = 0; i < 95; i++) {
            seed = 1664525 * seed + 1013904223;
            int x = 8 + (seed >>> 16) % (W-26), y = 9 + (seed & 65535) % (H-16);
            g.fill(x, y, x + 1 + (seed & 7), y+1, board ? 0x10fde7c1 : 0x13613e24);
        }
        for (int x : new int[]{8, W-12}) for (int y : new int[]{8, H-13}) {
            g.fill(x, y, x+4, y+4, 0xff60452b);
            g.fill(x, y, x+3, y+3, 0xffcca05d);
            g.fill(x, y, x+2, y+1, 0xfff9d288);
        }
        int rule = board ? GOLD : WINE;
        tower(g, 27, 21, rule);
        g.fill(18, 33, W-18, 34, rule);
        g.fill(18, 35, W-18, 36, board ? 0x689eae91 : 0x68653a1a);
    }

    private static void tower(GuiGraphics g, int x, int y, int c) {
        for (int i = -6; i <= 6; i += 5) g.fill(x+i, y-5, x+i+3, y-2, c);
        g.fill(x-6, y-2, x+7, y, c);
        g.fill(x-5, y, x-2, y+4, c);
        g.fill(x+3, y, x+6, y+4, c);
        g.fill(x-7, y+4, x+8, y+6, c);
    }

    private static void disk(GuiGraphics g, int x, int y, int r, int color) {
        for (int v = -r; v <= r; v++) {
            int w = (int)Math.sqrt(r*r-v*v);
            g.fill(x-w, y+v, x+w+1, y+v+1, color);
        }
    }

    private static void seal(GuiGraphics g, int x, int y, float impact) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(1 + .18f * impact, 1 + .18f * impact, 1);
        g.fill(-7, 6, -1, 22, WINE);
        g.fill(2, 6, 8, 24, 0xffa53d2a);
        disk(g, 1, 2, 15, 0x88542a1d);
        disk(g, 0, 0, 15, 0xff71271f);
        disk(g, 0, -1, 14, 0xffbf4431);
        disk(g, -1, -2, 12, 0xffe27047);
        disk(g, 0, 0, 12, 0xff7c251d);
        disk(g, 0, 1, 10, 0xffa93827);
        tower(g, 0, 0, 0xfff19561);
        g.pose().popPose();
    }

    /** Nib stroke along an original flourish, never a copy of the user's handwriting. */
    static void signature(GuiGraphics g, long elapsed) {
        int length = (int)Math.clamp(elapsed * 76 / 450, 0L, 76L);
        int y = 0;
        for (int i = 0; i < length; i++) {
            int v = (int)Math.round(Math.sin(.41 * i) * 7 * Math.exp(-i / 35.) + Math.cos(i * .15) * 2);
            g.fill(30+i, 165 + Math.min(v,y), 31+i, 166 + Math.max(v,y), 0xff20374e);
            y = v;
        }
        if (elapsed < 500) {
            for (int i = 0; i < 20; i++) {
                int x = 30 + length + i, z = 165 + y - i;
                int half = i < 5 ? 0 : Math.min(20-i, Math.min(i-4, 4));
                g.fill(x-half, z, x+1+half, z+1, 0xff52402d);
                if (half > 1) g.fill(x+1-half, z, x+half, z+1, PAPER);
            }
        }
        if (elapsed >= 530) seal(g, 326, 152, Math.max(0, 1 - (elapsed-530) / 160f));
    }
}
