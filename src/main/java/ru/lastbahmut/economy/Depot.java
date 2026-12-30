package ru.lastbahmut.economy;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Profile;

/** The rear ledger. All assignments (including production shifts) draw from one pool. */
public final class Depot {
    public enum Item { FOOD, GRAIN, FLOUR, TIMBER, STONE, COAL, ORE, IRON, MATERIAL, KIT, ARROWS, REINFORCED }
    public enum Recipe {
        FARM(6, "farm", Item.GRAIN, 100),
        MILL(3, "mill", Item.FLOUR, 80, Item.GRAIN, 80),
        BAKERY(3, "bakery", Item.FOOD, 80, Item.FLOUR, 80, Item.COAL, 8),
        LUMBER(4, "sawmill", Item.TIMBER, 80),
        QUARRY(6, "quarry", Item.STONE, 120),
        COAL(6, "coal", Item.COAL, 80),
        IRON(8, "mine", Item.ORE, 60),
        SMELTER(4, "workshop", Item.IRON, 40, Item.ORE, 40, Item.COAL, 10),
        WORKSHOP(4, "workshop", Item.MATERIAL, 40, Item.TIMBER, 40, Item.STONE, 20),
        SMITH(4, "workshop", Item.KIT, 8, Item.IRON, 16, Item.TIMBER, 8),
        ARROWS(4, "workshop", Item.ARROWS, 128, Item.TIMBER, 16, Item.IRON, 4),
        REINFORCED(4, "workshop", Item.REINFORCED, 10, Item.MATERIAL, 20, Item.IRON, 10);

        public final int team, quantity;
        public final String site;
        public final Item product;
        private final Map<Item,Integer> inputs = new EnumMap<>(Item.class);

        Recipe(int team, String site, Item product, int quantity, Object... costs) {
            this.team = team;
            this.site = site;
            this.product = product;
            this.quantity = quantity;
            for (int i = 0; i < costs.length; i += 2) inputs.put((Item)costs[i], (int)costs[i+1]);
        }
        private int deposit() {
            return switch (this) {
                case QUARRY -> 6000;
                case COAL -> 4000;
                case IRON -> 3000;
                default -> Integer.MAX_VALUE;
            };
        }
    }

    private static final int CYCLE = 600, CAPACITY = 10000;
    private static final class Job {
        int team, work, remaining, waiting;
        boolean reserved;
        Job(Recipe type) { remaining = type.deposit(); }
    }

    private int reserve, rationSeconds, drivers, lostDrivers, builders;
    private long consumed, delivered;
    private final Map<Item,Integer> items = new EnumMap<>(Item.class);
    private final Map<Recipe,Job> jobs = new EnumMap<>(Recipe.class);

    public Depot(Profile profile, int players, int difficulty) {
        reserve = profile.men(players);
        for (Item item : Item.values()) items.put(item, 0);
        for (Recipe type : Recipe.values()) jobs.put(type, new Job(type));
        items.put(Item.FOOD, profile.material(profile.men * 4, players, difficulty));
        items.put(Item.MATERIAL, Math.max(50,profile.material(profile.men * 2, players, difficulty)));
        items.put(Item.REINFORCED, Math.max(14,profile.material(profile.men/3, players, difficulty)));
        items.put(Item.KIT, profile.material(profile.men, players, difficulty));
        items.put(Item.ARROWS, profile.material(profile.men * 8, players, difficulty));
        items.put(Item.TIMBER, profile.material(128, players, difficulty));
        items.put(Item.STONE, profile.material(80, players, difficulty));
        items.put(Item.COAL, profile.material(32, players, difficulty));
        items.put(Item.IRON, profile.material(32, players, difficulty));
    }

    public int reserve() { return reserve; }
    public int builders() { return builders; }
    public boolean hire(int count) {
        if (!enlist(count,false)) return false;
        builders += count;
        return true;
    }
    public void releaseBuilders(int count) {
        if (count < 0 || count > builders) throw new IllegalArgumentException("Число строителей");
        if (count == 0) return;
        releaseStaff(count);
        builders -= count;
    }
    /** Validate both balances before touching either. A failed work order never consumes a partial cost. */
    public boolean fund(int basic, int reinforced) {
        if (basic < 0 || reinforced < 0 || basic > get(Item.MATERIAL) || reinforced > get(Item.REINFORCED)) return false;
        items.put(Item.MATERIAL,get(Item.MATERIAL)-basic);
        items.put(Item.REINFORCED,get(Item.REINFORCED)-reinforced);
        return true;
    }
    public void refund(int basic, int reinforced) {
        if (basic < 0 || reinforced < 0 || basic > CAPACITY || reinforced > CAPACITY)
            throw new IllegalArgumentException("Возврат материалов");
        give(Item.MATERIAL,basic);
        give(Item.REINFORCED,reinforced);
    }
    public void upgrade() {
        items.putIfAbsent(Item.REINFORCED,0);
        jobs.putIfAbsent(Recipe.REINFORCED,new Job(Recipe.REINFORCED));
    }
    public int drivers() { return drivers; }
    public int lostDrivers() { return lostDrivers; }
    public boolean driver() {
        if (!enlist(1, false)) return false;
        drivers++;
        return true;
    }
    public void releaseDriver(boolean alive) {
        if (drivers == 0) throw new IllegalStateException("Нет возницы");
        drivers--;
        if (alive) reserve++; else lostDrivers++;
    }
    public int get(Item item) { return items.get(item); }
    public long consumed() { return consumed; }
    public long delivered() { return delivered; }
    public int workers() {
        int sum = 0;
        for (Job job : jobs.values()) sum += job.team;
        return sum;
    }
    public boolean spend(Item type, int amount) {
        if (amount < 1 || get(type) < amount) return false;
        items.put(type, get(type) - amount);
        return true;
    }
    public void returnArrows(int quantity) {
        if (quantity < 0) throw new IllegalArgumentException("Число стрел");
        give(Item.ARROWS, quantity);
    }
    private void give(Item type, int amount) {
        items.put(type, Math.min(CAPACITY, get(type) + amount));
    }

    public boolean enlist(int count, boolean equip) {
        if (count < 1 || count > reserve || (equip && !spend(Item.KIT, count))) return false;
        reserve -= count;
        return true;
    }
    /** Orderlies and drivers do not take weapon kits from the armory. */
    public void releaseStaff(int count) {
        if (count < 1) throw new IllegalArgumentException("Число работников");
        reserve = Math.addExact(reserve, count);
    }
    public void release(int count, int arrows) {
        if (count < 1 || arrows < 0) throw new IllegalArgumentException("Численность отряда");
        reserve = Math.addExact(reserve, count);
        give(Item.KIT, count);
        give(Item.ARROWS, arrows);
    }

    public String assign(String recipe, int number) {
        Recipe type;
        try { type = Recipe.valueOf(recipe.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { return "Неизвестный вид производства"; }
        Job job = jobs.get(type);
        if (number < 0 || number > type.team) return "Мест на предприятии: " + type.team;
        if (number - job.team > reserve) return "Не хватает людей в резерве";
        reserve -= number - job.team;
        job.team = number;
        return recipe + " • рабочих " + number + "/" + type.team + ", резерв " + reserve;
    }

    /** Called once per simulated second. The caller decides which front sectors have a supply line. */
    public void second(int soldiers, Predicate<String> available) {
        second(soldiers, available, false);
    }

    public void second(int soldiers, Predicate<String> available, boolean needsHaul) {
        rationSeconds += soldiers + workers() + drivers + builders;
        int due = Math.min(get(Item.FOOD), rationSeconds / 900);
        if (due > 0) {
            spend(Item.FOOD, due);
            consumed += due;
        }
        rationSeconds %= 900;
        for (Recipe type : Recipe.values()) {
            Job job = jobs.get(type);
            if (job.team == 0 || job.remaining < type.quantity || !available.test(type.site)) continue;
            if (job.waiting > 0 || get(type.product) + type.quantity > CAPACITY) continue;
            if (!job.reserved) {
                if (type.inputs.entrySet().stream().anyMatch(e -> get(e.getKey()) < e.getValue())) continue;
                type.inputs.forEach(this::spend);
                job.reserved = true;
            }
            job.work += job.team;
            if (job.work >= CYCLE * type.team) {
                if (needsHaul && !type.site.equals("workshop") && !type.site.equals("bakery"))
                    job.waiting = type.quantity;
                else give(type.product, type.quantity);
                job.remaining -= type.quantity;
                job.work -= CYCLE * type.team;
                job.reserved = false;
            }
        }
    }

    public boolean waiting(Recipe type) { return jobs.get(type).waiting != 0; }
    public void load(Recipe type) {
        if (!waiting(type)) throw new IllegalStateException("Партия уже погружена");
        jobs.get(type).waiting = 0;
    }
    public boolean unload(Recipe type) {
        if (get(type.product) + type.quantity > CAPACITY) return false;
        give(type.product, type.quantity);
        return true;
    }

    boolean store(Trophies.Crate crate) {
        if (get(crate.item) + crate.quantity > CAPACITY) return false;
        give(crate.item, crate.quantity);
        return true;
    }

    static Map<Item,Integer> supplies(int players) {
        return Map.of(Item.FOOD,Profile.scale(100,players), Item.ARROWS,Profile.scale(256,players),
            Item.TIMBER,Profile.scale(128,players), Item.IRON,Profile.scale(32,players),
            Item.MATERIAL,Profile.scale(20,players));
    }

    boolean recover(Wreckage cargo) {
        for (var line : cargo.goods.entrySet())
            if (get(line.getKey())+line.getValue()>CAPACITY) return false;
        cargo.goods.forEach(this::give);
        return true;
    }

    public void deliver(int players) {
        supplies(players).forEach(this::give);
        reserve += Profile.scale(5, players);
        delivered++;
    }

    public String report() {
        return "Резерв " + reserve + " • Рабочие " + workers() + " • Возницы " + drivers + " • Пайки " + get(Item.FOOD)
            + " • Комплекты " + get(Item.KIT) + " • Стрелы " + get(Item.ARROWS)
            + " • Материалы " + get(Item.MATERIAL) + " • Усиленные " + get(Item.REINFORCED)
            + " • Строители " + builders + " • Дерево " + get(Item.TIMBER)
            + " • Камень " + get(Item.STONE) + " • Уголь " + get(Item.COAL)
            + " • Руда " + get(Item.ORE) + " • Слитки " + get(Item.IRON)
            + " • Зерно " + get(Item.GRAIN) + " • Мука " + get(Item.FLOUR);
    }

    public String shifts(Predicate<String> available) {
        StringBuilder text = new StringBuilder();
        for (Recipe type : Recipe.values()) {
            Job job = jobs.get(type);
            if (job.team == 0) continue;
            String state;
            if (!available.test(type.site)) state = "нет снабжения";
            else if (job.waiting > 0) state = "ожидает вывоза";
            else if (job.remaining < type.quantity) state = "истощено";
            else if (get(type.product) + type.quantity > CAPACITY) state = "склад заполнен";
            else if (!job.reserved && type.inputs.entrySet().stream().anyMatch(e -> get(e.getKey()) < e.getValue()))
                state = "нет сырья";
            else state = (job.work * 100 / (type.team * CYCLE)) + "%";
            text.append(" • ").append(type.name().toLowerCase(Locale.ROOT)).append(' ')
                .append(job.team).append('/').append(type.team).append(" (").append(state).append(')');
        }
        return text.toString();
    }

    public void validate() {
        if (reserve < 0 || builders < 0 || drivers < 0 || lostDrivers < 0 || rationSeconds < 0 || rationSeconds >= 900 || consumed < 0 || delivered < 0)
            throw new IllegalArgumentException("Повреждён резерв");
        for (Item i : Item.values()) if (get(i) < 0 || get(i) > CAPACITY)
            throw new IllegalArgumentException("Недопустимый остаток " + i);
        for (Recipe t : Recipe.values()) {
            Job job = jobs.get(t);
            if (job.team < 0 || job.team > t.team || job.work < 0 || job.work >= CYCLE * t.team
                || job.remaining < 0 || job.remaining > t.deposit() || (job.waiting != 0 && job.waiting != t.quantity))
                throw new IllegalArgumentException("Некорректное производство " + t);
        }
    }
}
