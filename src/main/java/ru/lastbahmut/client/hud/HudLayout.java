package ru.lastbahmut.client.hud;

/** Logical GUI pixels. The center, vanilla bars, scripted speech and effects keep their own space. */
public record HudLayout(int width, int height, int mapSize, int mapTop) {
    public static final int LEFT = 7;

    public static HudLayout fit(int width, int height, boolean map, boolean effects) {
        int top = effects ? 55 : LEFT;
        int available = height / 2 - top - 8;
        int size = map ? Math.min(available, Math.clamp(width / 6, 76, 132)) : 0;
        return new HudLayout(width, height, size < 56 ? 0 : size, top);
    }

    public int mapLeft() { return width - LEFT - mapSize; }
    public int leftWidth() {
        int right = mapSize > 0 ? mapLeft() - 8 : width - LEFT;
        return Math.min(364, right - LEFT);
    }
    /** Effects use up to two rows at the upper right, even when the map is off. */
    public int leftWidth(int effects) {
        return Math.min(leftWidth(),Math.max(154,width-2*LEFT-25*effects));
    }
    public int topLimit() { return height / 2 - 16; }

    /** Keep at least the wound headline or transport status visible when the prompt moves up. */
    public int promptLimit(boolean casualty,boolean aboard) {
        return topLimit()-(casualty?41:aboard?39:0);
    }

    /** Prefer the normal glance line. Move long offers above the crosshair on small displays. */
    public int promptTop(int boxHeight, int headerEnd) {
        int below = height - 94 - boxHeight;
        if (below >= height / 2 + 16) return below;
        return headerEnd + boxHeight <= topLimit() ? headerEnd : -1;
    }
}
