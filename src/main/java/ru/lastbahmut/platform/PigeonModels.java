package ru.lastbahmut.platform;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.intelligence.PostOffice.Bird;
import ru.lastbahmut.intelligence.PostOffice.Point;
import ru.lastbahmut.intelligence.PostOffice.Stage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Disposable projections. The game clock and the mail live in PostOffice, never in the displays. */
final class PigeonModels {
    private static final double SHOULDER = .105, ELBOW = .31;
    private static final List<Part> OPEN = loft(true), CLOSED = loft(false);
    private static final List<Part> FULL = bird(true,true), PLAIN = bird(true,false);
    private static final List<Part> FAR = bird(false,false), FAR_LETTER = bird(false,true);
    private static final List<Part> LANDED = roost();
    private final Map<Long,Model> models = new HashMap<>();

    void clear() {
        models.values().forEach(Model::clear);
        models.clear();
    }

    void update(ServerLevel level, PostOffice office, List<ServerPlayer> players, long tick) {
        Set<Long> live = new HashSet<>();
        for (var post : office.lofts()) {
            var stand = post.stand();
            if (nearest(players,stand) > 52 * 52 || !loaded(level,stand)) continue;
            long key = -post.id();
            live.add(key);
            Model model = models.computeIfAbsent(key,id -> new Model());
            model.draw(level,post.active() ? OPEN : CLOSED,stand,0,0,0,0,false);
        }
        int detailedBirds = 0;
        for (Bird flight : office.birds()) {
            boolean rested = flight.stage() == Stage.PERCHED;
            Point track = rested ? office.get(flight.destination()).stand() : flight.at();
            double range = nearest(players,track);
            if (range > 66 * 66 || !loaded(level,track)) continue;
            long key = flight.id();
            live.add(key);
            Model model = models.computeIfAbsent(key,id -> new Model());
            boolean close = range < (model.detailed ? 29 * 29 : 24 * 24) && detailedBirds < 8;
            if (close) detailedBirds++;
            model.detailed = close;
            List<Part> geometry = close ? (flight.letter() ? FULL : PLAIN) : (flight.letter() ? FAR_LETTER : FAR);
            double phase = tick * Math.PI / 4 + flight.id() * 1.27;
            // Shoulder leads the outer primaries. Short glides break the stroke on longer flights.
            double amplitude = flight.height() > 5 && (tick + key * 7) % 46 > 31 ? .18 : 1;
            double beat = rested ? 0 : amplitude * Math.sin(phase);
            double bend = rested ? 0 : amplitude * Math.sin(phase - .86);
            double y = track.y() + 1.54 + flight.height() + .042 * beat;
            double x = track.x(), z = track.z();
            if (rested) {
                // Spread waiting birds over the landing rail instead of piling them at its centre.
                geometry = LANDED;
                x += 1.26 + ((key % 4) - 1.5) * .32;
                z += .71;
                y = track.y() + 2.12;
            }
            model.draw(level,geometry,new Point(x,y,z),rested ? 0 : flight.yaw(),
                    rested ? 78 : -6 - 44 * beat,rested ? 90 : -2 - 54 * bend,
                    rested ? 0 : 7 * beat,true);
        }
        models.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey())) return false;
            entry.getValue().clear();
            return true;
        });
    }

    private static boolean loaded(ServerLevel level, Point p) {
        // The wing hinge or perch may be in an adjacent chunk. Never request a chunk ticket.
        int x0 = (int)Math.floor(p.x()-2) >> 4, x1 = (int)Math.floor(p.x()+2) >> 4;
        int z0 = (int)Math.floor(p.z()-2) >> 4, z1 = (int)Math.floor(p.z()+2) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (level.getChunkSource().getChunkNow(x,z) == null) return false;
        return true;
    }

    private static double nearest(List<ServerPlayer> players, Point p) {
        double nearest = Double.POSITIVE_INFINITY;
        for (var player : players)
            nearest = Math.min(nearest,player.distanceToSqr(p.x(),p.y(),p.z()));
        return nearest;
    }

    /** Local +Z points forward on the bird and outwards on a wing. Each hinge has its own pitch. */
    private static final class Model {
        private List<Part> layout = List.of();
        private final Map<Part, Display.BlockDisplay> parts = new HashMap<>();
        boolean detailed;

        void clear() {
            parts.values().forEach(Entity::discard);
            parts.clear();
        }

        void draw(ServerLevel level, List<Part> shape, Point at, float yaw,
                  double shoulder, double elbow, double bodyPitch, boolean moving) {
            if (layout != shape) {
                parts.entrySet().removeIf(e -> {
                    if (shape.contains(e.getKey())) return false;
                    e.getValue().discard();
                    return true;
                });
                layout = shape;
            }
            double heading = Math.toRadians(yaw);
            double angle = Math.toRadians(shoulder);
            for (Part part : shape) {
                var display = parts.get(part);
                boolean create = display == null || display.isRemoved();
                if (!create && !moving) continue;
                if (create) {
                    display = part.spawn(level,moving);
                    if (display == null) continue;
                }
                double x = at.x(), y = at.y(), z = at.z();
                float turn = yaw, pitch = (float) bodyPitch;
                if (part.wing != 0) {
                    double distance = SHOULDER;
                    if (part.outer) {
                        distance += ELBOW * Math.cos(angle);
                        y -= ELBOW * Math.sin(angle);
                    }
                    x += part.wing * distance * Math.cos(heading);
                    z += part.wing * distance * Math.sin(heading);
                    y += .053;
                    turn -= 90 * part.wing;
                    pitch = (float) (part.outer ? elbow : shoulder);
                }
                if (create || display.distanceToSqr(x,y,z) > .00001
                        || display.getXRot() != pitch || display.getYRot() != turn)
                    display.moveTo(x,y,z,turn,pitch);
                if (create && level.addFreshEntity(display)) parts.put(part,display);
            }
        }
    }

    /** Matrix transforms are constant for the entire life of a part. Motion only updates pose. */
    private record Part(Block block, double x, double y, double z, double w, double h, double d,
                        double roll, int wing, boolean outer) {
        Display.BlockDisplay spawn(ServerLevel level, boolean moving) {
            var display = EntityType.BLOCK_DISPLAY.create(level);
            if (display == null) return null;
            CompoundTag tag = display.saveWithoutId(new CompoundTag());
            tag.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));
            tag.putInt("teleport_duration",moving ? 2 : 0);
            double c = Math.cos(roll), s = Math.sin(roll);
            ListTag matrix = new ListTag();
            for (double v : new double[]{
                    c*w,-s*h,0,x-(c*w-s*h)*.5,
                    s*w,c*h,0,y-(s*w+c*h)*.5,
                    0,0,d,z-d*.5,
                    0,0,0,1}) matrix.add(FloatTag.valueOf((float)v));
            tag.put("transformation",matrix);
            if (block == Blocks.LANTERN) {
                var light = new CompoundTag();
                light.putInt("sky",15);
                light.putInt("block",15);
                tag.put("brightness",light);
            }
            display.load(tag);
            display.addTag(Actors.ACTOR);
            display.addTag("lb.post");
            display.addTag(moving ? "lb.pigeon" : "lb.loft");
            display.setInvulnerable(true);
            display.setNoGravity(true);
            display.noPhysics = true;
            return display;
        }
    }

    private static void box(List<Part> model, Block b, double x, double y, double z,
                            double width, double height, double depth) {
        model.add(new Part(b,x,y,z,width,height,depth,0,0,false));
    }

    private static void feather(List<Part> model, Block block, int side, boolean outer, double out,
                                double above, double forward, double span, double thickness, double chord) {
        model.add(new Part(block,-side*forward,above,out,chord,thickness,span,0,side,outer));
    }

    private static List<Part> bird(boolean close, boolean letter) {
        var m = new ArrayList<Part>();
        box(m,Blocks.LIGHT_GRAY_WOOL,0,0,0,.285,.23,.49);
        box(m,Blocks.CYAN_TERRACOTTA,0,.082,.198,.232,.22,.187);
        box(m,Blocks.GRAY_CONCRETE,0,.212,.274,.197,.176,.208);
        box(m,Blocks.YELLOW_TERRACOTTA,0,.197,.417,.084,.052,.095);
        box(m,Blocks.GRAY_WOOL,0,.025,-.35,.265,.06,.265);
        if (close) {
            box(m,Blocks.WHITE_WOOL,0,-.074,.042,.244,.124,.312);
            box(m,Blocks.CYAN_WOOL,0,.119,.205,.237,.06,.198);
            box(m,Blocks.QUARTZ_BLOCK,0,.228,.373,.083,.061,.055);
            box(m,Blocks.BLACK_WOOL,0,.028,-.48,.272,.048,.077);
            for (int side : new int[]{-1,1}) {
                box(m,Blocks.ORANGE_CONCRETE,.102*side,.244,.312,.014,.052,.046);
                box(m,Blocks.BLACK_CONCRETE,.111*side,.244,.315,.008,.031,.028);
                box(m,Blocks.ORANGE_CONCRETE,.073*side,.246,.38,.048,.045,.014);
                box(m,Blocks.BLACK_CONCRETE,.073*side,.247,.389,.028,.028,.009);
                box(m,Blocks.WHITE_CONCRETE,.119*side,.076,.226,.016,.046,.09);
                box(m,Blocks.RED_TERRACOTTA,.067*side,-.125,-.152,.036,.032,.144);
            }
        }
        if (letter) {
            box(m,Blocks.BROWN_CONCRETE,0,-.01,-.062,.293,.255,.052);
            box(m,Blocks.BIRCH_PLANKS,0,-.166,-.077,.29,.081,.087);
            box(m,Blocks.RED_CONCRETE,0,-.168,-.077,.062,.092,.098);
        }
        for (int side : new int[]{-1,1}) {
            feather(m,Blocks.LIGHT_GRAY_CONCRETE,side,false,.15,0,-.012,.351,.078,.304);
            feather(m,Blocks.WHITE_WOOL,side,true,.121,0,.012,.263,.059,.236);
            feather(m,Blocks.GRAY_WOOL,side,true,.319,.002,.036,.15,.046,.184);
            if (!close) continue;
            feather(m,Blocks.BLACK_WOOL,side,false,.119,.043,-.043,.034,.022,.235);
            feather(m,Blocks.GRAY_CONCRETE,side,false,.218,.042,-.046,.043,.023,.228);
            feather(m,Blocks.LIGHT_GRAY_WOOL,side,false,.123,-.008,-.18,.215,.039,.083);
            for (int k = 0; k < 3; k++) {
                double span = .185 - k*.052;
                feather(m,k == 0 ? Blocks.BLACK_WOOL : Blocks.GRAY_CONCRETE,side,true,.355+span*.5,
                        .004,.101-k*.061,span,.032,.055);
            }
        }
        return List.copyOf(m);
    }

    private static List<Part> roost() {
        var m = new ArrayList<Part>();
        perched(m,0,0,0);
        box(m,Blocks.BIRCH_PLANKS,.13,-.048,-.068,.064,.08,.159);
        box(m,Blocks.RED_CONCRETE,.139,-.047,-.068,.067,.088,.045);
        return List.copyOf(m);
    }

    private static void perched(List<Part> m,double x,double y,double z) {
        box(m,Blocks.LIGHT_GRAY_WOOL,x,y,z,.241,.247,.327);
        box(m,Blocks.CYAN_TERRACOTTA,x,y+.151,z+.116,.203,.196,.183);
        box(m,Blocks.GRAY_CONCRETE,x,y+.274,z+.151,.166,.146,.166);
        box(m,Blocks.YELLOW_TERRACOTTA,x,y+.26,z+.264,.07,.043,.09);
        box(m,Blocks.BLACK_WOOL,x,y-.057,z-.241,.18,.042,.183);
        for (int side : new int[]{-1,1}) {
            box(m,Blocks.GRAY_WOOL,x+.115*side,y+.016,z-.053,.06,.134,.267);
            box(m,Blocks.ORANGE_TERRACOTTA,x+.059*side,y-.142,z+.022,.026,.067,.086);
            box(m,Blocks.BLACK_CONCRETE,x+.085*side,y+.293,z+.187,.015,.029,.03);
        }
    }

    private static List<Part> loft(boolean active) {
        var m = new ArrayList<Part>();
        // Keep the HQ spawn and the adjacent road open. The table sits left of the dovecote.
        double x = 1.26;
        box(m,Blocks.COBBLESTONE,x,.125,0,1.08,.25,1.05);
        box(m,Blocks.STRIPPED_SPRUCE_LOG,x,.97,0,.39,1.62,.39);
        box(m,Blocks.DARK_OAK_PLANKS,x,1.71,0,1.74,.19,1.31);
        box(m,Blocks.BIRCH_PLANKS,x,2.38,0,1.47,1.21,1.04);
        for (int side : new int[]{-1,1}) {
            box(m,Blocks.SPRUCE_LOG,x+side*.716,2.36,0,.106,1.2,1.15);
            for (double y : new double[]{2.16,2.69}) {
                box(m,active ? Blocks.BLACK_CONCRETE : Blocks.SPRUCE_PLANKS,
                        x+side*.334,y,.53,.324,.325,.043);
                box(m,Blocks.DARK_OAK_PLANKS,x+side*.334,y+.165,.554,.205,.072,.054);
            }
            m.add(new Part(Blocks.RED_TERRACOTTA,x+.47*side,3.239,0,1.177,.158,1.51,-side*.553,0,false));
        }
        box(m,Blocks.OAK_PLANKS,x,1.919,.705,1.65,.088,.47);
        box(m,Blocks.OAK_PLANKS,x,2.461,.599,1.63,.081,.25);
        box(m,Blocks.OAK_PLANKS,x,3.024,0,1.22,.21,1.16);
        box(m,Blocks.SPRUCE_PLANKS,x,3.203,0,.651,.214,1.16);
        box(m,Blocks.DARK_OAK_LOG,x,3.54,0,.156,.164,1.62);
        box(m,Blocks.DARK_OAK_LOG,x,4.035,0,.074,1.087,.077);
        box(m,active ? Blocks.CYAN_WOOL : Blocks.RED_WOOL,x+.432,4.306,0,.792,.401,.053);
        box(m,Blocks.BIRCH_PLANKS,x+.307,4.306,.027,.077,.398,.024);
        box(m,Blocks.SPRUCE_PLANKS,-.812,.853,-.961,1.915,.159,.901);
        for (int side : new int[]{-1,1})
            box(m,Blocks.DARK_OAK_WOOD,-.812+side*.69,.42,-.961,.179,.829,.597);
        box(m,Blocks.BIRCH_PLANKS,-.705,.949,-.962,.972,.038,.6);
        box(m,Blocks.WHITE_WOOL,-.726,.977,-.952,.806,.024,.493);
        box(m,Blocks.RED_CONCRETE,-.536,.995,-.984,.095,.028,.091);
        box(m,Blocks.BARREL,-1.47,1.032,-.972,.394,.245,.501);
        if (active) {
            box(m,Blocks.LANTERN,.732,1.405,.388,.512,.59,.512);
            perched(m,x+.318,2.685,.687);
        }
        return List.copyOf(m);
    }
}
