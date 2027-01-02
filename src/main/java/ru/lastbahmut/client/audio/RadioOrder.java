package ru.lastbahmut.client.audio;

/** Cut points measured on the two edited voice takes, in milliseconds from playback start. */
enum RadioOrder {
    RU("intro.order_ru", 3590, 8830, 11380, 13100),
    EN("intro.order_en", 3630, 7270, 9780, 11200);

    final String sound;
    private final int[] ends;

    RadioOrder(String sound, int... ends) {
        this.sound = sound;
        this.ends = ends;
    }

    static RadioOrder forLanguage(String language) {
        return "ru_ru".equals(language) ? RU : EN;
    }

    int line(long elapsed) {
        if (elapsed < 0) return 0;
        for (int i = 0; i < ends.length; i++) if (elapsed < ends[i]) return i + 1;
        return 0;
    }
}
