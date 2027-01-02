import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Uniform swatches shared by all regiments. UV layout is 128 x 64, at two texels per unit. */
final class Regiment {
    private static final int GOLD=0xd6a345, LIGHT=0xffdb79, SEAM=0x291e1c, HIDE=0x674026,
            EDGE=0x9a6636, BLACK=0x211d22, LINEN=0xeed89f;
    private final BufferedImage sheet=new BufferedImage(256,128,BufferedImage.TYPE_INT_RGB);

    static void bake(Path assets) throws IOException {
        signs(assets);
        var atlas=new Regiment();
        atlas.paint(0,0,256,128,0xffffff);
        atlas.side(0,0x563b38,0x35262b,0x783c36,0xa83232);
        atlas.side(64,0x304966,0x1a2941,0x37658e,0x3684b4);
        Path dir=Files.createDirectories(assets.resolve("textures/entity"));
        ImageIO.write(atlas.sheet,"png",dir.resolve("regiment.png").toFile());
    }

    private void paint(int x,int y,int w,int h,int color) {
        for(int i=x;i<x+w;i++)for(int j=y;j<y+h;j++) {
            // Light basket weave. No per-entity tint pass or runtime randomisation.
            int weave=color==0xffffff?0:((i*37+j*17+i*j*7)&15)-8;
            sheet.setRGB(i,j,clamp((color>>16)+weave)<<16 | clamp(((color>>8)&255)+weave)<<8
                    | clamp((color&255)+weave));
        }
    }

    private static int clamp(int value) {return Math.max(0,Math.min(255,value));}

    private void side(int x,int wool,int shadow,int facing,int stripe) {
        paint(x,0,64,96,wool);
        // Tunic. Waist belt and collar wrap around all four faces.
        paint(x,8,48,3,shadow);
        paint(x,8,48,2,stripe);
        paint(x,10,48,1,GOLD);
        paint(x,25,48,5,SEAM);
        paint(x,26,48,3,HIDE);
        paint(x,26,48,1,EDGE);
        for(int front:new int[]{x+8,x+32}) {
            paint(front+7,11,1,14,shadow);
            for(int u:new int[]{front,front+12}) {
                paint(u,11,4,1,facing);
                paint(u,27,4,4,SEAM);
                paint(u,26,4,3,HIDE);
                paint(u,27,4,1,EDGE);
                paint(u+1,28,1,1,GOLD);
            }
        }
        for(int i=0;i<4;i++) {
            paint(x+16,12+i*4,2,2,shadow);
            paint(x+16,12+i*4,1,1,LIGHT);
        }
        paint(x+19,14,4,2,shadow);
        paint(x+19,14,4,1,GOLD);
        paint(x+20,14,2,1,LINEN);
        for(int i=0;i<18;i++) {
            // Diagonal cross-belt on the front and reverse of the same shoulder.
            for(int px:new int[]{x+8+i*12/18,x+44-i*12/18}) {
                paint(px,8+i,4,1,SEAM);
                paint(px+1,8+i,2,1,HIDE);
                paint(px+1,8+i,1,1,EDGE);
            }
        }
        paint(x+11,13,4,3,GOLD);
        paint(x+12,14,2,1,HIDE);
        paint(x+14,26,4,3,GOLD);
        paint(x+15,27,2,1,SEAM);
        // The entire cap band is just one cuboid, including the enamel and brass badge.
        paint(x,40,64,16,wool);
        paint(x,56,64,6,shadow);
        paint(x,56,64,1,GOLD);
        paint(x,57,64,3,stripe);
        paint(x,61,64,1,BLACK);
        paint(x+17,60,14,1,HIDE);
        paint(x+22,57,4,3,GOLD);
        paint(x+23,56,2,4,LIGHT);
        paint(x+23,58,2,1,shadow);
        for(int p:new int[]{17,30})paint(x+p,60,1,1,LIGHT);
        sleeve(x,8,32,wool,shadow,stripe);
        sleeve(x+32,4,16,wool,shadow,stripe);
        // Trousers and riding boots use the existing leg bone. No animated boot mesh.
        paint(x,96,32,32,shadow);
        paint(x+3,104,1,13,stripe);
        paint(x+19,104,1,13,stripe);
        paint(x,116,32,12,SEAM);
        paint(x,116,32,2,HIDE);
        paint(x,122,32,1,HIDE);
        paint(x,126,32,2,BLACK);
    }

    private void sleeve(int x,int depth,int length,int wool,int shadow,int stripe) {
        int y=64+depth;
        paint(x,64,length,depth+22,wool);
        paint(x+depth,64,depth,depth,stripe);
        paint(x+depth,65,depth,1,GOLD);
        paint(x,y,length,3,stripe);
        paint(x,y+3,length,1,GOLD);
        paint(x,y+17,length,5,shadow);
        paint(x,y+17,length,1,GOLD);
        paint(x,y+18,length,2,stripe);
        for(int u=0;u<length;u+=depth)paint(x+u,y+4,1,13,shadow);
    }

    // Own pixel stencils, in FieldIcon order. Ten square cells with a one-pixel ink keyline.
    private static void signs(Path assets) throws IOException {
        var image=new BufferedImage(96,60,BufferedImage.TYPE_INT_ARGB);
        // Soldier, section, sergeant, casualty, medic, stretcher, engineer, commander
        row(image,0,"""
                ...####... ....##.... ....++.... ....++.... ....##.... .......... ...ooo.... ....++....
                ..######.. ...####... ...++++... ....++.... ....##.... .......... ..o.+.oo.. ..++++++..
                .ooo++ooo. .oo.##.oo. ..++..++.. .......... ....##.... .##....... .oo.+.ooo. .ooo++ooo.
                ...####... ooo....ooo .++....++. ...####... ...####... .##.ooooo. .oo.+.ooo. ...####...
                ...####... .oo.##.oo. ++..##..++ ..#oooo#.. ########## ....#####. oooooooooo ...####...
                ....##.... ...####... ...####... ...####... ########## ########## ...####... ....##....
                ..oo..oo.. oo.####.oo ..##..##.. ....##.... ...####... oo......oo ...####... ..oo..oo..
                .ooo++ooo. oo.####.oo .##....##. .ooo##ooo. ....##.... .+......+. ....##.... +.oo++oo.+
                oooo++oooo oo.####.oo ##......## oooo..oooo ....##.... .+......+. ..oo..oo.. ++.o++o.++
                oooooooooo ...####... .......... oo.++++.oo ....##.... .......... .oooooooo. ++oo++oo++
                """);
        // Covered wagon, ambulance, cart, horse, crate, road, bridge, closure
        row(image,1,"""
                ..#####... ..#####... .......... ..o..o.... .......... ....##.... .......... .++....++.
                .#######.. .###.###.. .......... ..ooooo... ++++++++++ ...#..#... .o......o. ++++..++++
                ##oo#oo##. ####.####. .......... .o.oooo... +#......#+ ...#..#... .o......o. .++++.+++.
                ##..#..##. ##.....##. +++++++... .oooo.oo.. +.#....#.+ ..#....#.. .o..++..o. ..++++++..
                ##..#..##. ####.####. .++++++... oooo..ooo. +..#..#..+ ..#.++.#.. .o++..++o. ...++++...
                +++++++++. ++++.++++. .oooooo+++ oo....ooo. +...##...+ .#..++..#. ++++++++++ ...++++...
                ++++++++++ ++++++++++ .+++++++.. ......ooo. +..#..#..+ .#......#. ########## ..++++++..
                .##...##.. .##...##.. ..###..... .....oooo. +.#....#.+ #...++...# .o......o. .+++.++++.
                #..#.#..#. #..#.#..#. ..#+#..... ....ooooo. +#......#+ #...++...# .o......o. ++++..++++
                .##...##.. .##...##.. ..###..... ...oooooo. ++++++++++ #...++...# oo......oo .++....++.
                """);
        // Immediate danger, aim, flag, radio, order, up, down, time
        row(image,2,"""
                ....++.... ....##.... .+........ ....##.... ...++++... ....##.... ....oo.... ...####...
                ....++.... ..oo##oo.. .+#####... ..o....o.. .++++++++. ...####... ....oo.... .##....##.
                ...++++... .o......o. .+######## .o..oo..o. .##....##. ..######.. ....oo.... .#..+...#.
                ...+..+... .o......o. .+#######. o..o..o..o .##....##. .###..###. ....oo.... #...+....#
                ..++..++.. ##..++..## .+######## o.o.++.o.o .##.oo.##. ###....### ##..oo..## #...+....#
                ..++..++.. ##..++..## .+...##### o.o.++.o.o .##....##. ##..oo..## ###....### #....++..#
                .++++++++. .o......o. .+........ .o..++..o. .##.oo.##. ....oo.... .###..###. #........#
                .+++..+++. .o......o. .+........ ..o.++.o.. .##....##. ....oo.... ..######.. .#......#.
                ++++++++++ ..oo##oo.. .+........ ....++.... .########. ....oo.... ...####... .##....##.
                ++++++++++ ....##.... .+........ ...++++... ..######.. ....oo.... ....##.... ...####...
                """);
        // Timber, rubble, ingot, bread, ammunition, dressing, hammer, spade
        row(image,3,"""
                ......++.. .......... .......... ....###... ....+..... .##....... ..oooo.... ....+++...
                .....++++. ...oooo... .......... ..##.###.. .+..+..+.. ##+#...... .oooooo... ....+.+...
                ....++++++ ..oooooo.. ...######. .###..###. .+..#..+.. #+++#..... .ooooooo.. ....+++...
                ...+++..++ .ooo.oooo. ..######o. .####.###. .#.###.#.. .#+###.... ooo..oooo. .....+....
                ..+++..++o .oo...ooo. .######oo. ###.###### ###ooo###. ..##+##... oo.++.ooo. .....+....
                .+++..++o. ooo..oo.oo oooooo.oo. ###..##### ###ooo###. ...##+##.. ..++...oo. ...ooooo..
                .##..++o.. oo..ooo.oo oooooo.oo. ####.##### ooooooooo. ....###+#. .++.....o. ...ooooo..
                #++#++o... o.oooo...o oooooo.o.. .####.###. ooooooooo. .....#+++# ++........ ...ooooo..
                #++#+o.... .oooo.ooo. oooooo.... ..###.##.. ooooooooo. ......#+## ++........ ....ooo...
                .##....... ..oooooo.. .......... ...####... +++.++.++. .......##. .......... .....o....
                """);
        // Porter, heavy wagon, sleigh, locomotive, wreck, field gun, ladder, gate
        row(image,4,"""
                ..###..... .......... .......... .##....... .......... .......... .oo....oo. ....##....
                .#####.... .+++..+++. .....###.. ..##..++++ .......... ........oo .oo++++oo. ..######..
                ..###.++++ .+#+..+#+. .#..#####. ......+..+ .++....++. .....ooooo .oo....oo. .##....##.
                ...#..+##+ .+++..+++. .#..#####. .ooo..+..+ ..++..++.. ..oooooo.. .oo++++oo. ##.oooo.##
                ..###.+##+ oooooooooo .++++++++. ..o...+..+ ...++++... ooooo...+. .oo....oo. ##.o..o.##
                .#o##.++++ ++++++++++ .++++++++. oooooo++++ .ooo++ooo. oooo..+++. .oo++++oo. ##.oooo.##
                #.o##..... ++++++++++ ..o....o.. oooooooooo ...++++... ...###..+. .oo....oo. ##.o..o.##
                ..o..o.... .##.##.##. ..o....o.# ++++++++++ ..++..++.. ..##+##... .oo++++oo. ##.o..o.##
                ..o...o... #.+#.+#.+# #########. .##..###.. .++....++. ...###.... .oo....oo. ##.o..o.##
                .oo...oo.. .##.##.##. .......... .......... oo......oo .......... .oo....oo. ##......##
                """);
        var dir=Files.createDirectories(assets.resolve("textures/gui/field"));
        ImageIO.write(image,"png",dir.resolve("signs.png").toFile());
    }

    private static void row(BufferedImage image,int row,String stencil) {
        String[] lines=stencil.lines().toArray(String[]::new);
        if (lines.length!=10) throw new IllegalArgumentException("Expected 10 rows of pixels");
        for (int y=0;y<10;y++) {
            String[] tiles=lines[y].split(" ");
            if (tiles.length!=8) throw new IllegalArgumentException(lines[y]);
            for (int i=0;i<8;i++) {
                if (tiles[i].length()!=10) throw new IllegalArgumentException(tiles[i]);
                for (int x=0;x<10;x++) {
                    int color=switch(tiles[i].charAt(x)) {
                        case '#' -> 0xfffff0c1; // paper
                        case '+' -> 0xffe4ad55; // brass
                        case 'o' -> 0xffa3c6cd; // steel
                        case '.' -> 0;
                        default -> throw new IllegalArgumentException(tiles[i]);
                    };
                    if (color==0) continue;
                    int u=i*12+x+1, v=row*12+y+1;
                    for (int a=u-1;a<=u+1;a++) for (int b=v-1;b<=v+1;b++)
                        if (image.getRGB(a,b)==0) image.setRGB(a,b,0xff211d22);
                    image.setRGB(u,v,color);
                }
            }
        }
    }
}
