package ru.lastbahmut.client.arrival;

/** The button hitboxes follow both axes of the paper in scaled GUI units. */
record DocumentLayout(int x, int y, float sx, float sy) {
    static final int W = 372, H = 237;

    static DocumentLayout fit(int width, int height, int notifications) {
        int reserved = Math.min(height - 1, Math.max(0, notifications));
        float full = Math.min(1.45f, height / (H + 10f));
        float below = (height - reserved) / (H + 10f);
        float beside = (width - 160) / (W + 10f);
        // Prefer a centered sheet. Move it left only when it gains useful type size.
        boolean left = reserved > 0 && Math.min(beside, full) > below + .05f;
        int top = left ? 0 : reserved;
        int available = left ? width - 160 : width;
        float sy = Math.min(Math.min(full, (height - top) / (H + 10f)), available / (W + 10f));
        float sx = Math.min(Math.min(1.45f, available / (W + 10f)), sy * 1.18f);
        int x = Math.round(Math.min((width - W * sx) / 2, available - W * sx - 5));
        int y = Math.round(Math.max(top + 3, (height - H * sy) / 2));
        return new DocumentLayout(x, y, sx, sy);
    }

    int left(int at) { return x + Math.round(at * sx); }
    int top(int at) { return y + Math.round(at * sy); }
}
