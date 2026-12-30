import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Original 16-unit field kit. Models face south; texture names refer to the installed game. */
public class FieldModels {
    static final String P="spruce_planks", H="stripped_spruce_log", W="dark_oak_planks", O="oak_planks",
        B="black_concrete", M="polished_deepslate", D="deepslate_tiles",
        G="green_terracotta", C="cyan_terracotta", Y="yellow_terracotta", A="smooth_stone",
        T="brown_mushroom_block", F="packed_mud", S="sandstone", L="shroomlight", Z="polished_blackstone",
        U="raw_gold_block";
    static final List<Object> parts=new ArrayList<>();
    static final Gson JSON=new Gson();
    static final Map<String,String> textures=new TreeMap<>();
    static Path folder;
    static String tex(String s){return "minecraft:block/"+s;}

    static void cuboid(String mat,double a,double b,double c,double d,double e,double f) {
        part(mat,a,b,c,d,e,f,null);
    }

    static void part(String mat,double a,double b,double c,double d,double e,double f,Map<String,Object> rotation) {
        if(a>=d || b>=e || c>=f || Math.min(a,Math.min(b,c))< -16 || Math.max(d,Math.max(e,f))>32)
            throw new IllegalArgumentException(mat);
        textures.put(mat,tex(mat));
        var faces=new TreeMap<String,Object>();
        for(String side:List.of("up","down","north","south","west","east")){
            double width=side.equals("west")||side.equals("east")?f-c:d-a;
            double height=side.equals("up")||side.equals("down")?f-c:e-b;
            faces.put(side,Map.of("texture","#"+mat,"uv",List.of(0,0,Math.min(16,width),Math.min(16,height))));
        }
        var el=new TreeMap<String,Object>();
        el.put("from",List.of(a,b,c));
        el.put("to",List.of(d,e,f));
        el.put("faces",faces);
        if(rotation!=null)el.put("rotation",rotation);
        parts.add(el);
    }

    static void save(String id,String particle) throws IOException {
        var variants=new TreeMap<String,Object>();
        var directions=List.of("south","west","north","east");
        for(int i=0;i<4;i++)variants.put("facing="+directions.get(i),Map.of("model","lastbahmut:block/"+id,"y",i*90));
        Files.writeString(folder.resolve("blockstates/"+id+".json"),JSON.toJson(Map.of("variants",variants)));
        textures.put("particle",tex(particle));
        Files.writeString(folder.resolve("models/block/"+id+".json"),JSON.toJson(Map.of(
                "textures",textures,"elements",parts)));
        textures.clear();
        parts.clear();
    }

    static void sack(double x,double y,double z,double w,double h,double depth,String cloth) {
        cuboid(cloth,x+.6,y,z+.45,x+w-.6,y+h,z+depth-.45);
        cuboid(cloth,x+.1,y+.65,z+.1,x+w-.1,y+h-.65,z+depth-.1);
        cuboid(F,x+w-.25,y+1,z+depth*.46,x+w+.1,y+h-.85,z+depth*.6);
    }

    static void dugout() throws IOException {
        for(int layers:new int[]{1,3}){
            for(int i=0;i<layers;i++) {
                int h=layers==1?6:5;
                sack(0,i*h,i%2,16,h,7,i%2==0?T:F);
                int seam=i%2==1?10:6;
                sack(0,i*h,8,seam,h,8,i==1?F:T);
                sack(seam,i*h,8,16-seam,h,8,i==1?T:F);
            }
            save(layers==1?"bags_low":"bag",F);
        }
        for(String name:List.of("shore","shore_post","shore_lit")) {
            for(int i=0;i<4;i++)cuboid(i%2==1?P:H,0,i*4,0,16,i*4+3.87,1);
            if(!name.equals("shore")){
                cuboid(W,1,0,1,3.8,16,2.1);
                for(int y:new int[]{2,13})cuboid(M,1.9,y,2,2.9,y+1,2.35);
            }
            if(name.equals("shore_lit")){
                cuboid(M,7,9,1,12,10,5);
                cuboid(M,7,3,1,12,4,5);
                cuboid(L,7.4,4,1,11.6,9,4.6);
                for(int x:new int[]{7,11})cuboid(D,x,4,4.5,x+.85,9,5);
            }
            save(name,P);
        }
        for(boolean step:new boolean[]{false,true}){
            cuboid(W,0,0,0,16,14,16);
            for(int i=0;i<4;i++){
                cuboid(i%2==0?P:H,i*4+.08,14,0,i*4+3.92,16,16);
                for(int z:new int[]{2,13})cuboid(M,i*4+1.6,16,z,i*4+2.4,16.08,z+.9);
            }
            if(step){
                for(int z:new int[]{0,15}) for(int y:new int[]{1,10})cuboid(H,0,y,z-.1,16,y+3,z+1.1);
                for(int x:new int[]{1,12})cuboid(W,x,0,-.4,x+2,14,16.4);
                cuboid("yellow_concrete",1,16.09,4,15,16.16,6);
                for(int i=0;i<4;i++)cuboid("yellow_concrete",3+i,16.09,8+i,13-i,16.16,9+i);
            }
            save(step?"fire_step":"walk",P);
        }
        for(String name:List.of("beam","top","roof_edge","ridge")){
            int base=name.equals("roof_edge")?9:name.equals("ridge")?10:16;
            cuboid(W,0,0,0,16,base-3,16);
            for(int i=0;i<4;i++)cuboid(i%2==0?H:P,4*i,base-3,0,4*i+3.9,base,16);
            if(name.equals("beam") || name.equals("ridge")){
                cuboid(W,4,base,0,12,base+2,16);
                for(int z:new int[]{1,13})cuboid(M,3.8,base,z,12.2,base+2.2,z+2);
            }
            save(name,W);
        }
    }

    static void rivets(double z){
        for(int x:new int[]{1,13})for(int y:new int[]{2,12})cuboid(A,x,y,z,x+1.5,y+1.5,z+.5);
    }
    static void rooms() throws IOException {
        cuboid(M,0,0,0,16,16,16);
        cuboid(C,.45,.45,16,15.55,15.55,16.55);
        cuboid(M,0,14,16,16,16,17);rivets(16.55);
        save("plate",M);
        cuboid(M,0,0,0,16,16,16);
        cuboid(B,1,2,16,15,14,16.1);
        for(int y=3;y<=13;y+=3)cuboid(C,1,y,16,15,y+1,17.4);
        save("vent",M);
        cuboid(M,0,0,0,16,10,16);
        sack(0,10,1,16,4,7,F);sack(0,10,8,16,4,8,T);
        cuboid(C,.5,.5,16,15.5,9.5,16.7);
        save("sill",M);
        for(String name:List.of("crate","case","desk","shelf")){
            boolean metal=name.equals("case");
            String edge=metal?M:W;
            if(name.equals("desk")){
                for(int x:new int[]{1,12})for(int z:new int[]{1,12})cuboid(W,x,0,z,x+3,14,z+3);
                cuboid(H,0,13,0,16,16,16);
            } else if(name.equals("shelf")){
                cuboid(W,0,0,0,16,16,2);
                for(int y:new int[]{0,7,14})cuboid(P,0,y,0,16,y+2,16);
                for(int x:new int[]{0,14})cuboid(H,x,0,0,x+2,16,16);
                for(int i=0;i<3;i++)cuboid(i==1?G:M,3+i*3,2,4,5+i*3,6,12);
                cuboid("bookshelf",2,9,1,14,14,13);
            } else {
                cuboid(metal?G:P,.4,0,.4,15.6,15,15.6);
                for(int x:new int[]{1,12})cuboid(edge,x,0,0,x+3,16,16);
                for(int y:new int[]{0,12})cuboid(edge,0,y,.1,16,y+2,15.9);
                for(double z:new double[]{0,15.7}){
                    cuboid(metal?Y:S,5,5,z,11,10,z+.3);
                    cuboid(B,6,7,z-.05,9,7.8,z+.35);
                }
            }
            save(name,P);
        }
        // A timber wireless set, brass tuning dials, linen scale and two wound coils.
        cuboid(W,1,0,1,15,9,12);
        cuboid(P,1.4,.7,12,14.6,8.3,12.4);
        for(int x:new int[]{2,12})cuboid(M,x,0,.8,x+1,9.3,12.6);
        cuboid(B,4,4,12.35,12,7.6,12.6);
        cuboid(S,4.4,4.5,12.55,11.6,7.2,12.85);
        for(int x:new int[]{5,6,7,9,10})cuboid(W,x,6.1,12.8,x+.28,7.1,13);
        cuboid(Y,7.7,4.4,12.83,8.1,7.6,13.1);
        for(int x:new int[]{4,10}) {
            cuboid(Z,x,1.1,12.3,x+2,3.3,13.3);
            cuboid(Y,x+.4,1.5,13.2,x+1.6,2.9,13.6);
            cuboid(M,x,9,4,x+2,13,6);
            for(double y=9.6;y<13;y+=1) cuboid("copper_block",x-.5,y,3.5,x+2.5,y+.65,6.5);
        }
        save("radio",W);
        cuboid(D,0,0,0,16,16,16);
        cuboid("blue_terracotta",0,2,16,16,14,16.3);
        cuboid(S,2,6,16.4,14,10,16.7);
        cuboid(S,6,3,16.4,10,13,16.7);
        cuboid(M,3,0,16,13,2,20);
        cuboid(L,4,-.4,16,12,1,19);save("sign",D);
        cuboid(H,0,0,0,16,16,16);
        for(int x:new int[]{2,12})cuboid(M,x,0,-.2,x+2,16,16.2);
        save("strut",P);
    }

    static void artillery() throws IOException {
        // Oak spokes and eight fellies inside a narrow iron tyre. Local +X is the outer hub.
        for(int i=-2;i<2;i++) {
            var rot=Map.<String,Object>of("origin",List.of(8,13,8),"axis","x","angle",22.5*i);
            part(H,6.9,2,7.23,9.1,24,8.77,rot);
            part(O,6.92,12.23,-3,9.08,13.77,19,rot);
        }
        for(int j:new int[]{0,45}){
            var rot=Map.<String,Object>of("origin",List.of(8,13,8),"axis","x","angle",j);
            for(int y:new int[]{0,23})part(P,5.6,y,2.8,10.4,y+3,13.2,rot);
            for(int y:new int[]{0,25})part(M,5.39,y,2.6,10.61,y+1,13.4,rot);
            for(int z:new int[]{-5,18})part(P,5.6,7.8,z,10.4,18.2,z+3,rot);
            for(int z:new int[]{-5,20})part(M,5.39,7.6,z,10.61,18.4,z+1,rot);
            for(int y:new int[]{1,24})part(Y,10.35,y,7.52,10.72,y+1,8.48,rot);
            for(int z:new int[]{-4,19})part(Y,10.35,12.52,z,10.72,13.48,z+1,rot);
        }
        cuboid(M,0,11,6,14,15,10);
        cuboid(W,4,9.5,4.5,11,16.5,11.5);
        cuboid(Y,11,10,5,12,16,11);
        cuboid(Z,12,10.7,5.7,14,15.3,10.3);
        cuboid("cut_copper",14,11.5,6.5,15,14.5,9.5);
        save("wheel",P);

        // Timber carriage, iron straps and a screw jack with a turned wooden handle.
        cuboid(P,3,0,0,13,7,16);
        cuboid(H,2,6,0,14,8,16);
        for(int z:new int[]{1,11}) {
            cuboid(M,1.7,0,z,14.3,8.4,z+2);
            for(int x:new int[]{3,12})cuboid(Y,x,8.38,z+.5,x+1,8.75,z+1.5);
        }
        save("trail",P);
        cuboid(M,1,0,1,15,2,15);
        cuboid(W,3,2,3,13,7,16);
        cuboid(H,3,6,3,13,8,16);
        cuboid(M,6,7,6,10,12,10);
        cuboid(Y,5,10,5,11,13,11);
        cuboid(W,1,11,7,15,13,9);
        for(int x:new int[]{1,14})cuboid(M,x,10.7,6.7,x+1,13.3,9.3);
        save("jack",M);
        cuboid(M,0,10,4,16,16,12);
        cuboid(P,2,4,0,14,16,15);
        cuboid(W,0,14,0,16,19,15);
        for(int x:new int[]{1,12})cuboid(M,x,7,0,x+3,20,16);
        save("bed",W);

        // Brass breech, sight leaf and elevation crank.
        cuboid(M,2,2,0,14,14,16);
        for(int z:new int[]{0,12})cuboid(Y,1.6,1.6,z,14.4,14.4,z+2);
        cuboid(Z,3,3,-1,13,13,2);
        cuboid("cut_copper",4,4,-1.7,12,12,1);
        cuboid(M,5,5,-2,11,11,-1.5);
        cuboid(Y,7,6,-3,9,10,-2);
        cuboid(W,1,10,10,3,17,12);
        cuboid(Y,0,16,9,4,18,14);
        cuboid(M,12,6,6,17,9,9);
        cuboid(Y,16,1,6,18,9,9);
        cuboid(W,16,1,6,21,3,9);
        save("breech",M);

        // Stepped blued-steel barrel and a flared muzzle with a recessed bore.
        for(String name:List.of("tube","muzzle")){
            boolean muzzle=name.equals("muzzle");
            cuboid(M,4,5,0,12,11,16);cuboid(M,5,4,0,11,12,16);
            cuboid(Y,3.6,4.6,0,12.4,11.4,1);
            cuboid(Y,4.6,3.6,0,11.4,12.4,1);
            if(muzzle){
                cuboid(B,4.4,4.4,15,11.6,11.6,16.1);
                for(double n:new double[]{3,11}){
                    cuboid(Z,n,4,12,n+2,12,18);
                    cuboid(Z,4,n,12,12,n+2,18);
                }
                cuboid(Y,4,3.5,10,12,12.5,11);
                cuboid(Y,3.5,4,10,12.5,12,11);
                cuboid(M,7,12,14,9,14,16);
            } else {
                for(int x:new int[]{3,10})cuboid(W,x,1,0,x+3,4,16);
                cuboid(D,5,12,1,11,13,6);
            }
            save(name,M);
        }
        cuboid(M,0,1,11,16,11,14);
        cuboid(C,1,2,14,15,10,14.4);
        cuboid(M,2,11,11,14,13,14);
        cuboid(Y,2,12,14,14,12.6,14.6);
        for(int x:new int[]{1,13})for(int y:new int[]{2,9})cuboid(A,x,y,14.4,x+1.4,y+1.4,15);
        save("shield",M);
        for(int i=0;i<3;i++){
            int x=1+i*5;
            cuboid(Y,x,0,4,x+4,8,8);
            cuboid(U,x,0,4,x+4,1,8);
            cuboid(G,x,8,4,x+4,11,8);
            cuboid(Z,x+1,11,5,x+3,13,7);
        }
        save("shells",Y);
    }

    public static void main(String[] args) throws IOException {
        folder=Path.of(args[0],"assets","lastbahmut");
        Files.createDirectories(folder.resolve("blockstates"));
        Files.createDirectories(folder.resolve("models/block"));
        dugout();rooms();artillery();
        Regiment.bake(folder);
    }
}
