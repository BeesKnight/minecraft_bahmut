package ru.lastbahmut.maps;

import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;

import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** North-up, one opaque ARGB pixel per world column. No client or live level required. */
public final class Atlas {
    private final int width, height;
    private final int[] pixels;
    /** Retain the construction mask without keeping a second 20 MB texture on the heap. */
    public static final class Ground {
        public static final Ground EMPTY=new Ground(null);
        private final BattleMap map;
        private final int width,height;
        private final BitSet buildable,roads;
        private Ground(BattleMap map) {
            this.map=map;
            width=map==null?0:map.width();
            height=map==null?0:map.length();
            buildable=new BitSet(width*height);
            roads=new BitSet(width*height);
        }
        /** Original ground, excluding roofs, trees and live changes. */
        public int feet(int x,int z) {
            if(map==null)throw new IllegalStateException("Atlas is not ready");
            return map.feet(x,z);
        }
        public boolean road(int x,int z) {
            return x>=0 && z>=0 && x<width && z<height && roads.get(x+z*width);
        }
        public boolean clear(int x,int z) {
            return x>=0 && z>=0 && x<width && z<height && buildable.get(x+z*width);
        }
    }
    private final Ground ground;
    public Ground ground() { return ground; }
    public boolean clear(int x,int z) { return ground.clear(x,z); }

    private Atlas(BattleMap map) {
        width = map.width();
        height = map.length();
        this.ground = new Ground(map);
        this.pixels = new int[width * height];
    }

    public static Atlas render(String profile) {
        return render(BattleMap.load(profile));
    }

    public static Atlas render(BattleMap map) {
        Atlas page = new Atlas(map);
        Survey survey=new Survey(map,page.ground);
        survey.paint(page.pixels);
        return page;
    }

    public int width() { return width; }
    public int height() { return height; }
    public int[] pixels() { return pixels; }

    /** Scratch buffers are discarded after printing the page. */
    private static final class Survey {
        private final BattleMap map;
        private final int w, h, river, seed;
        private final Tile[] tile;
        private final byte[] top;
        // All distances saturate at 100, so one signed byte per cell suffices.
        private final byte[] road, wood, field, ash;
        private final float[] wash;
        private final byte[] shadow;
        private final boolean winter;
        private final int stride,lines;
        private final float[] lattice;

        Survey(BattleMap map,Ground ground) {
            this.map = map;
            winter=map.id().equals("long");
            w = map.width();
            h = map.length();
            river = map.point("bridge").z();
            seed = Long.hashCode(map.seed());
            // Adjacent snow pixels interpolate the same handful of lattice values.
            // Reuse the hash samples exactly, without changing the noise frequency.
            stride=w/7+8;
            lines=h/7+8;
            lattice=new float[stride*lines];
            for(int j=0;j<lines;j++) for(int i=0;i<stride;i++) lattice[j*stride+i]=hash(i-1,j-1);
            int n = w * h;
            tile = new Tile[n];
            top = new byte[n];
            Arrays.fill(tile, DIRT);
            Arrays.fill(top, (byte) 63);
            road = new byte[n];
            wood = new byte[n];
            ash = new byte[n];
            shadow = new byte[n];
            Arrays.fill(road, (byte) 100);
            Arrays.fill(wood, (byte) 100);
            Arrays.fill(ash, (byte) 100);
            var plan=MapPlan.forMap(map);
            project(plan);
            boolean pasture=!winter;
            for (int i = 0; i < n; i++) {
                Tile t=tile[i];
                int x=i%w,z=i/w;
                if(plan.road(x,z)) {
                    ground.roads.set(i);
                    road[i]=0;
                }
                if(top[i]==map.feet(x,z)-1 && (t==DIRT || t==PODZOL || t==COARSE_DIRT || t==SNOW_BLOCK)) {
                    if(!ground.roads.get(i))ground.buildable.set(i);
                    if(t==DIRT) pasture=true;
                }
                if (leaf(tile[i])) wood[i] = 0;
                if (tile[i] == BASALT && i > 0 && i < n - 1
                        && tile[i - 1] == COARSE_DIRT && tile[i + 1] == COARSE_DIRT) ash[i] = 0;
                if (top[i] > 63) cast(i);
                if (top[i] < 63) bankShadow(i,x,z);
            }
            distance(road);
            distance(wood);
            distance(ash);
            // Only meadows use neighbouring wash samples and proximity to ploughland.
            // In winter the snow colour can be calculated directly while painting.
            if(!pasture) {
                field=null;
                wash=null;
                return;
            }
            field=new byte[n];
            wash=new float[n];
            Arrays.fill(field,(byte)100);
            for (int i = 0; i < n; i++) {
                wash[i]=wash(i%w,i/w);
                if (tile[i] == PODZOL || (road[i] > 0 && ash[i] > 8 && tile[i] == COARSE_DIRT)) field[i] = 0;
            }
            distance(field);
        }

        private float wash(int x,int z) {
            float u=x+noise(x,z,32)*13,v=z+noise(x+190,z,37)*13;
            return noise(u,v,87)*.67f+noise(u+32,v,41)*.33f;
        }

        // Replay each chunk in plan order so demolished blocks reveal the material below.
        // Most chunks only add blocks. For them, update the top surface directly.
        // Use the full slice stack only where AIR can reveal an earlier layer.
        private void project(MapPlan plan) {
            int minY = 62, maxY = 63;
            var fills = plan.fills();
            for (var f : fills) {
                minY = Math.min(minY, f.y() - 1);
                maxY = Math.max(maxY, f.y() + f.dy() - 1);
            }
            Tile[] chunk = new Tile[(maxY - minY + 1) * 256];
            for(int z0=0;z0<h;z0+=16) for(int x0=0;x0<w;x0+=16) {
                var part=plan.chunk(x0>>4,z0>>4);
                boolean cut=false;
                for(var f:part) if(f.tile()==AIR) {cut=true;break;}
                if(cut) {
                    Arrays.fill(chunk, AIR);
                    Arrays.fill(chunk, 0, (64 - minY) * 256, DIRT);
                }
                for(var f:part) {
                    if(f.tile()==BARRIER) continue;
                    projectRow(f,minY,cut?chunk:null);
                }
                if(cut) scan(chunk,z0*w+x0,minY);
            }
        }

        private void projectRow(MapPlan.Fill f,int minY,Tile[] chunk) {
            int peak=f.y()+f.dy()-1;
            for (int z = f.z(); z < f.z() + f.dz(); z++) {
                int start=z*w+f.x();
                if(chunk==null) {
                    for(int i=start;i<start+f.dx();i++) if(peak>=top[i]) {
                        tile[i]=f.tile();
                        top[i]=(byte)peak;
                    }
                } else {
                    int local = (z & 15) * 16 + (f.x() & 15);
                    for (int y = f.y(); y <=peak; y++) {
                        int index = (y - minY) * 256 + local;
                        Arrays.fill(chunk, index, index + f.dx(), f.tile());
                    }
                }
            }
        }

        private void scan(Tile[] chunk, int origin, int minY) {
            int nx = Math.min(16, w - origin % w);
            int nz = Math.min(16, h - origin / w);
            for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
                int index = chunk.length - 256 + z * 16 + x;
                while (index >= 256 && chunk[index] == AIR) index -= 256;
                int i = origin + z * w + x;
                tile[i] = chunk[index];
                top[i] = (byte) (minY + index / 256);
            }
        }

        // Two chamfer passes in thirds of a block give smooth verges and woodland boundaries.
        private void distance(byte[] d) {
            for (int pass = 0; pass < 2; pass++) {
                int step = pass == 0 ? 1 : -1;
                for (int z = 1; z < h - 1; z++) for (int x = 1; x < w - 1; x++) {
                    int i = step == 1 ? z * w + x : d.length - 1 - z * w - x;
                    int j = i - step * w;
                    int axial = Math.min(d[i - step], d[j]) + 3;
                    int diagonal = Math.min(d[j - 1], d[j + 1]) + 4;
                    d[i] = (byte) Math.min(d[i], Math.min(axial, diagonal));
                }
            }
        }

        private void cast(int i) {
            int x = i % w, z = i / w;
            int rise = top[i] - 63;
            for (int y = 1; y <= rise; y++) {
                int dx = (y * 5 + 6) / 10, dz = (y * 7 + 4) / 10;
                if (x + dx >= w || z + dz >= h) break;
                int j = i + dz * w + dx;
                if (top[j] + y > top[i] + 1) continue;
                int shade = 110 - y * 2;
                shadow[j] = (byte) Math.max(shadow[j], shade);
            }
        }

        // Below the datum the silhouette of a cut is defined by the bank above it.
        // Consult only immutable elevations. No observation or dynamic world layer
        // is sampled across a player's visibility boundary.
        private void bankShadow(int i,int x,int z) {
            for(int step=1;step<=6;step++) {
                int u=x-(step*5+6)/10,v=z-(step*7+4)/10;
                if(u<0 || v<0)break;
                int lip=map.feet(u,v)-1;
                if(lip>=top[i]+step) {
                    shadow[i]=(byte)Math.max(shadow[i],94-step*7);
                    return;
                }
            }
        }

        void paint(int[] pixels) {
            if(pixels.length<1_000_000 || ForkJoinPool.getCommonPoolParallelism()<3) {
                paint(pixels,0,h);
                return;
            }
            // Two disjoint ranges. Keep other processors available to the game.
            var south=CompletableFuture.runAsync(()->paint(pixels,h/2,h));
            paint(pixels,0,h/2);
            south.join();
        }

        private void paint(int[] pixels,int from,int to) {
            for (int z = from; z < to; z++) for (int x = 0; x < w; x++) {
                int i = z * w + x;
                Tile t = tile[i];
                int grain = (hash(x, z) >>> 28) - 8;
                int c;
                boolean surface=top[i]+1==map.feet(x,z);
                if (t == WATER || t == PACKED_ICE) {
                    c = water(x, z, t == PACKED_ICE);
                } else if (t == SNOW_BLOCK && surface && winter) {
                    c = snowfield(x,z,i);
                } else if (t == SNOW_BLOCK && surface) {
                    int pasture=meadow(x,z,i);
                    float value=(((pasture>>16)&255)*.28f+((pasture>>8)&255)*.62f+(pasture&255)*.1f)/190;
                    c=mix(0x446268,0xeee9d9,value*.87f+.09f);
                    if(road[i]<11)c=mix(c,0xb08e67,.55f-road[i]*.05f);
                    if(Math.abs(z-river)<map.riverRadius()+7)c=mix(c,0x6a949e,.42f);
                } else if (t == DIRT && surface) {
                    c = meadow(x, z, i);
                } else if (road[i] == 0 && surface &&
                        (t == PACKED_MUD || t == COARSE_DIRT || t == MUD || t == ANDESITE)) {
                    c = switch (t) {
                        case PACKED_MUD -> 0xf2d6a0;
                        case COARSE_DIRT -> 0xe2bc83;
                        case ANDESITE -> 0xd5bc95;
                        default -> 0xc19a6c;
                    };
                } else {
                    c = feature(i, x, z, t);
                }
                if (x > 0 && z > 0 && x < w - 1 && z < h - 1) {
                    if(surface && t!=WATER && t!=PACKED_ICE) {
                        // Illuminate actual contours from the north-west. A lower cut
                        // remains legible even when no roof casts a shadow over it.
                        int north=map.feet(x,z-1),west=map.feet(x-1,z);
                        int east=map.feet(x+1,z),south=map.feet(x,z+1);
                        int light=Math.clamp(east+south-west-north,-2,2);
                        c=tone(c,light*13+Math.clamp((top[i]-63)*3,-18,12));
                    }
                    int soft = shadow[i - w] + shadow[i + w] + shadow[i - 1] + shadow[i + 1];
                    if (soft + shadow[i] != 0)
                        c = mix(c, 0x162d31, (soft + 3 * shadow[i]) / (leaf(t) ? 3000f : 1580f));
                }
                pixels[i] = 0xff000000 | tone(c, grain / 2);
            }
        }

        private int snowfield(int x,int z,int i) {
            float streak = noise(x*.42f,z*1.6f,12)*.17f + noise(x,z,7)*.09f;
            int c = mix(0x9caec0,0xf5f2e3,.60f + wash(x,z)*.56f + streak);
            if (wood[i]<60) {
                c = mix(c,0x597c78,.75f-wood[i]/74f+streak);
                c = mix(c,0x2d514f,.78f-wood[i]/20f+streak);
            }
            if (ash[i]<42) c=mix(c,0x6a6561,.80f-ash[i]/45f+streak);
            int bank=Math.abs(z-river)-map.riverRadius();
            if (bank<12) c=mix(c,0x749aa9,.60f-bank/18f+streak);
            if (road[i]<13) c=mix(c,0x846e58,.85f-road[i]/16f+streak);
            return c;
        }

        // Fine ink washes follow changes in pasture colour and vegetation density.
        private int meadow(int x, int z, int i) {
            float detail = noise(x, z, 14) * .20f + noise(x + 49, z, 5) * .12f;
            float growth = wash[i] + detail;
            int c = mix(0x85aa7f, 0xdac990, .48f + growth * .9f);
            // Fade ink on steep gradients to avoid aliasing, and keep it hairline thin
            // when the same colour extends across a large area.
            if (x > 0 && z > 0 && x < w - 1 && z < h - 1) {
                float dx = wash[i + 1] - wash[i - 1], dz = wash[i + w] - wash[i - w];
                float spread = .005f + (Math.abs(dx) + Math.abs(dz)) * .42f;
                float delta = Math.abs(wash[i] - Math.round(wash[i] * 6) / 6f);
                float ink = Math.max(0, 1 - delta / spread) * Math.min(1, .035f / spread);
                c = tone(c, (int) (94 * (dx + dz) - 19 * ink));
            }
            float dapples = noise(x + 47, z, 3);
            if (wood[i] < 65) {
                float cover = 1 - wood[i] / 43f + detail * 1.35f + dapples * .19f;
                c = mix(c, 0x548361, cover * .75f);
                if (wood[i] < 24) {
                    float undergrowth = 1 - wood[i] / 19f + dapples * .55f;
                    c = mix(c, 0x305b43, undergrowth * .65f);
                    c = tone(c, (int) (11 * dapples + ((hash(x, z) >>> 27) - 16) * undergrowth));
                }
            }
            if (ash[i] < 90) {
                float burn = 1 - ash[i] / 58f + dapples * .15f + detail;
                c = mix(c, 0x99805f, burn * .8f);
                c = mix(c, 0x534d3f, .88f - ash[i] / 23f + .27f * dapples);
            }
            int bank = Math.abs(z - river) - map.riverRadius();
            if (bank < 13) {
                c = mix(c, 0x507e63, (.89f - bank / 13f) * .65f + detail + dapples * .14f);
                if (bank < 6 && !map.terrain().ice() && dapples > -.25f)
                    c = mix(c, 0x4c6c3e, .18f + (hash(x, z) & 31) / 58f);
            }
            if (field[i] < 15) c = mix(c, 0xd9bb78, 1 - field[i] / 15f);
            if (road[i] < 15) {
                c = mix(c, 0xd0b680, .85f - road[i] / 18f + detail);
                if (road[i] <= 4) c = mix(c, 0x816646, .72f);
            }
            return c;
        }

        private int water(int x, int z, boolean ice) {
            float ripple = noise(x * .37f, z * 2.8f, 4);
            int margin = map.riverRadius() - Math.abs(z - river);
            // An oxbow may curve towards either bank. Measure its shallows against the
            // actual outline at this level instead of extrapolating the main channel.
            if(margin<0 && ice)margin=iceMargin(x,z);
            float depth = margin / 6f + .27f * noise(x, z, 15) + ripple * .08f;
            int c = mix(ice ? 0xb0d5d0 : 0x77beb2, ice ? 0x397d97 : 0x225f76, depth);
            if (margin == 0) c = mix(c, 0xe9f3d9, .25f + ripple * .18f);
            float glint = noise(x * .27f, z * 3f, 3);
            return tone(c, (int) (ripple * 10 + Math.max(0, glint - .67f) * 154));
        }

        private int iceMargin(int x,int z) {
            int i=z*w+x;
            for(int r=1;r<=6;r++) {
                if(x<r || z<r || x+r>=w || z+r>=h)return r-1;
                for(int sign=-1;sign<=1;sign+=2) {
                    int dx=i+r*sign,dz=i+w*r*sign;
                    if(tile[dx]!=PACKED_ICE || tile[dz]!=PACKED_ICE ||
                            top[dx]!=top[i] || top[dz]!=top[i])return r-1;
                }
            }
            return 6;
        }

        private int feature(int i, int x, int z, Tile t) {
            int c = switch (t) {
                case STONE_SLAB, TUFF_SLAB, POLISHED_ANDESITE, SMOOTH_STONE, CHISELED_TUFF,
                        STONE_STAIRS_NORTH, STONE_STAIRS_SOUTH, STONE_STAIRS_WEST, STONE_STAIRS_EAST -> 0xaaa593;
                case CHISELED_DEEPSLATE, DEEPSLATE_SLAB, DEEPSLATE_TOP, POLISHED_BLACKSTONE_SLAB,
                        SLATE_STAIRS_EAST, SLATE_STAIRS_WEST, SLATE_STAIRS_NORTH, SLATE_STAIRS_SOUTH,
                        IRON_GRILLE_X, IRON_GRILLE_Z, CHAIN_X, CHAIN_Z, CHAIN, BASALT_X, BASALT_Z -> 0x536064;
                case SPRUCE_BEAM_X, SPRUCE_BEAM_Z, DARK_OAK_SLAB, WOOD_RAIL_X, WOOD_RAIL_Z -> 0x66442d;
                case SPRUCE_SLAB, SPRUCE_TOP, WOOD_STAIRS_NORTH, WOOD_STAIRS_EAST, WOOD_STAIRS_SOUTH,
                        WOOD_STAIRS_WEST, STRIPPED_BEAM_X, STRIPPED_BEAM_Z -> 0xa9774e;
                case RED_SANDSTONE_SLAB, RED_STAIRS_NORTH, RED_STAIRS_EAST,
                        RED_STAIRS_SOUTH, RED_STAIRS_WEST, BRICK_SLAB -> 0xaf5635;
                case GREEN_CARPET, MOSS_CARPET -> 0x56744b;
                case WEATHERED_COPPER, COPPER_GRATE -> 0x48776b;
                case CUT_SANDSTONE_SLAB -> 0xcbb27b;
                case HANGING_LIGHT, HANGING_SOUL, LIT_CANDLES -> 0xffdc87;
                case OAK_LEAVES, SPRUCE_LEAVES -> 0x295940;
                case WHITE_WOOL, WHITE_CONCRETE, WHITE_BANNER, WHITE_TERRACOTTA -> 0xf8efcd;
                case RED_WOOL, RED_CONCRETE, RED_BANNER -> 0xb3412a;
                case BLUE_WOOL, BLUE_BANNER, BLUE_CONCRETE -> 0x2d6287;
                case MOSS_BLOCK, GREEN_WOOL -> 0x60724a;
                case YELLOW_CONCRETE, HAY_BLOCK -> 0xe9b44e;
                case RED_TERRACOTTA, BRICKS -> 0xb45939;
                case LIGHT_GRAY_CONCRETE, ANDESITE -> 0xb1ac9d;
                case STONE_BRICKS, CHISELED_STONE_BRICKS, CRACKED_STONE_BRICKS -> 0x9a937b;
                case MOSSY_STONE_BRICKS -> 0x7f8164;
                case COBBLESTONE, TUFF_BRICKS, POLISHED_TUFF -> 0x807d72;
                case POLISHED_DEEPSLATE, COBBLED_DEEPSLATE, DEEPSLATE_BRICKS -> 0x505c5c;
                case ANVIL, BASALT, COAL_ORE, COAL_BLOCK -> 0x272d2e;
                case IRON_BLOCK, IRON_BARS, LODESTONE -> 0xc7c8b7;
                case LANTERN, SHROOMLIGHT, SEA_LANTERN, SOUL_LANTERN -> 0xffda73;
                case SPRUCE_PLANKS -> top[i]+1==map.feet(x,z) ? (z % 3 == 0 ? 0xa8754a : 0xd9a969) : 0xa56c44;
                case DARK_OAK_LOG, DARK_OAK_PLANKS, SPRUCE_LOG -> 0x5c4230;
                case GRAVEL -> 0xadac94;
                case CLAY -> 0xb9c7af;
                case SNOW_BLOCK -> map.id().equals("long") ? 0xdce9ed : 0xd5dfcd;
                case WHITE_CARPET -> map.id().equals("long") ? 0xdee8e7 : 0xbb915f;
                case PODZOL -> 0xb68b53;
                case COARSE_DIRT -> ash[i] < 9 ? 0x594e40 : 0xcaa565;
                case PACKED_MUD, DIRT -> 0x9b805b;
                default -> 0xbb915f;
            };
            if (x == 0 || z == 0 || x == w - 1 || z == h - 1) return c;
            int y = top[i], north = top[i - w], west = top[i - 1], south = top[i + w], east = top[i + 1];
            int light = slope(y, north) + slope(y, west) - slope(y, south) - slope(y, east);
            if (leaf(t)) {
                if (map.id().equals("long"))
                    return tone(c, light * 12 + (hash(x,z) & 31) - 7);
                if (north < y || west < y) c = mix(c, 0x8aac5b, .49f);
                if (north < y && west < y && south < y && east < y) c = 0x94b662;
                return tone(c, light * 11 + (hash(x, z) & 31) - 16);
            }
            if (t == STONE_BRICKS && Math.abs(z - river) <= map.riverRadius() + 2)
                return mix(c, 0x2a211c, .55f);
            if (y >= 64 && y - Math.min(Math.min(north, west), Math.min(south, east)) > 2)
                return mix(c, 0x251f1c, .50f);
            return tone(c, light * 14);
        }

        private static int slope(int y, int neighbour) {
            return Math.clamp(y - neighbour, -1, 1);
        }

        private static boolean leaf(Tile t) {
            return t == SPRUCE_LEAVES || t == OAK_LEAVES;
        }

        private int hash(int x, int z) {
            int h = seed ^ x * 0x9e3779b9 ^ z * 0x7f4a7c15;
            h = (h ^ h >>> 16) * 0x7feb352d;
            h = (h ^ h >>> 15) * 0x846ca68b;
            return h ^ h >>> 16;
        }

        private float noise(float x, float z, int scale) {
            float u = x / scale, v = z / scale;
            int a = (int) Math.floor(u), b = (int) Math.floor(v);
            float dx = u - a, dz = v - b;
            dx *= dx * (3 - 2 * dx);
            dz *= dz * (3 - 2 * dz);
            if(a>=-1 && b>=-1 && a+2<stride && b+2<lines) {
                int p=(b+1)*stride+a+1;
                float n=lattice[p]*(1-dx)+lattice[p+1]*dx;
                float s=lattice[p+stride]*(1-dx)+lattice[p+stride+1]*dx;
                return (n*(1-dz)+s*dz)/2147483648f;
            }
            float n = hash(a, b) * (1 - dx) + hash(a + 1, b) * dx;
            float s = hash(a, b + 1) * (1 - dx) + hash(a + 1, b + 1) * dx;
            return (n * (1 - dz) + s * dz) / 2147483648f;
        }
    }

    private static int mix(int a, int b, float weight) {
        int f = Math.clamp((int) (weight * 256), 0, 256);
        int rb = (a & 0xff00ff) * (256 - f) + (b & 0xff00ff) * f;
        int g = (a & 0xff00) * (256 - f) + (b & 0xff00) * f;
        return (rb & 0xff00ff00 | g & 0xff0000) >>> 8;
    }

    private static int tone(int rgb, int delta) {
        return Math.clamp((rgb >> 16) + delta, 0, 255) << 16
                | Math.clamp((rgb >> 8 & 255) + delta, 0, 255) << 8
                | Math.clamp((rgb & 255) + delta, 0, 255);
    }
}
