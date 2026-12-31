package ru.lastbahmut.economy;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;

/** One manifest moves between debris and the recovery wagon. Its identity survives repeated losses. */
final class Wreckage {
    final long id;
    final boolean human;
    final int site;
    final Map<Item,Integer> goods = new EnumMap<>(Item.class);
    double x,z;
    long booking;
    // Zero denotes loose cargo only, including manifests saved before vehicle recovery.
    long chassis;

    Wreckage(long origin,boolean human,int site) {
        this.id = origin;
        this.human = human;
        this.site = site;
    }

    boolean spill(double x,double z) {
        this.x=x;
        this.z=z;
        booking=0;
        goods.replaceAll((item,count) -> count/2);
        goods.values().removeIf(count -> count < 1);
        return !goods.isEmpty() || chassis>0 && site<0;
    }

    int boxes() {
        int n=0;
        for (var entry : goods.entrySet()) {
            int capacity=Logistics.units(entry.getKey());
            n+=Math.ceilDiv(entry.getValue(),capacity);
        }
        return n;
    }

    String label() {
        var text=new StringJoiner(", ");
        goods.forEach((item,amount) -> {
            String name=Logistics.name(item);
            text.add(name+" × "+amount);
        });
        return text.length()==0?"без груза":text.toString();
    }

    void validate(BattleMap map,long next,Set<Long> origins,Set<Integer> shipped,Trophies trophies) {
        if (id < 1 || id >= next || !origins.add(id) || booking < 0 || booking >= next || site < -1
                || site >= map.flags().size() || !(x>=0 && x<map.width() && z>=0 && z<map.length())
                || chassis<0 || chassis>id || goods.isEmpty() && chassis==0
                || goods.size()>7 || goods.values().stream().anyMatch(v -> v < 1 || v > 2560)
                || boxes()>20) throw new IllegalArgumentException("Повреждён манифест обломков №"+id);
        if (site>=0) {
            var crate=Trophies.Crate.values()[site%3];
            if (!shipped.add(site) || !trophies.shipped(site,crate) || goods.size()!=1
                    || goods.getOrDefault(crate.item,0)<1 || goods.get(crate.item)>crate.quantity/2)
                throw new IllegalArgumentException("Повторный груз со знамени");
        }
    }
}
