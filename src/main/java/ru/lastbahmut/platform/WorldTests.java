package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import com.mojang.authlib.GameProfile;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.dimension.LevelStem;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.siege.FireControl;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.platform.map.MapBuilder;

/** Vanilla GameTestServer bakes a flat preset with an empty dimension registry.
 * Parse the same level stem against its real registries and build in its disposable world. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class WorldTests {
    // These adapters require Minecraft types, so use the real NeoForge test classpath.
    private static void siegeSave(GameTestHelper test) {
        var gson=new com.google.gson.Gson();
        var control=new FireControl();
        var a=new Blueprint(Blueprint.Kind.GUN,250,100,0,1);
        var b=new Blueprint(Blueprint.Kind.GUN,286,446,0,-1);
        control.schedule(new FireControl.Station(a,6,0,true,true),"1",250,200,
                FireControl.Round.SMOKE,3,10,10,true);
        control.schedule(new FireControl.Station(b,6,0,true,true),FireControl.ENEMY,260,310,
                FireControl.Round.HE,3,0,10,true);
        var raw=gson.toJsonTree(new Siege()).getAsJsonObject();
        raw.add("control",gson.toJsonTree(control));
        var restored=gson.fromJson(raw,Siege.class);
        var marks=new java.util.ArrayList<Board.Mark>();
        restored.marks(marks,250,100,null);
        test.assertTrue(marks.size()==1,"Siege report mixed up allied and enemy orders");
        test.assertTrue(marks.getFirst().x()==250,"Siege report mixed up allied and enemy orders");
        test.assertTrue(marks.getFirst().z()==200,"Siege report mixed up allied and enemy orders");
        test.assertTrue(restored.report(15).size()==1,"Siege report mixed up allied and enemy orders");
        test.assertTrue(restored.report(15).getFirst().contains("Дымовой"),"Missing allied battery or invalid default");
        test.assertTrue(!(gson.toJson(restored).contains("models")),"Unexpected siege state");

        var legacy=new com.google.gson.Gson().fromJson("{\"shells\":[],\"sites\":[],\"jobs\":[]}",FieldWorks.class);
        test.assertTrue(legacy.siege!=null,"Missing siege defaults");
        test.assertTrue(legacy.siege.report(1).isEmpty(),"Missing allied battery or invalid default");
        test.assertTrue(!(legacy.siege.crater(250,110)),"Unexpected siege state");
        test.assertTrue(!(legacy.siege.smoke(250,110)),"Unexpected siege state");

    }

    private static void buildAndFire(GameTestHelper test,Match m,FakePlayer player,FakePlayer ally) {
        var level=test.getLevel();
        int x=109,z=153;
        // A flat fixture in the disposable GameTest world, entirely away from the evacuation corridor.
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=66;dz++)for(int y=61;y<83;y++)
            level.setBlock(new BlockPos(x+dx,y,z+dz),(y<64?Blocks.DIRT:Blocks.AIR).defaultBlockState(),2);
        for(int u=5;u<=8;u++)for(int v=8;v<=13;v++)level.getChunk(u,v);
        int materials=m.campaign.materials(),reserve=m.campaign.reserve();
        String cmd="plan gun 109 153 2 1 0 2";
        player.setPos(x-5,64,z+.5);
        Orders.execute(level,ally,m,cmd);
        test.assertTrue(m.campaign.materials()==materials,"Scout spent the commander's materials");
        String response=Orders.execute(level,player,m,cmd);
        Orders.execute(level,player,m,cmd);
        test.assertTrue(m.campaign.materials()==materials-16 && m.s.works.queue(8).size()==1,
                "Duplicate plan or denied approval: "+response);
        // The real front has a solid foundation. A hole below a deep cut must stop the order before payment.
        var foundation=new BlockPos(107,61,164);
        level.setBlock(foundation,Blocks.AIR.defaultBlockState(),2);
        String unsupported=Orders.execute(level,player,m,"plan ditch 107 164 2 4 0 1");
        test.assertTrue(unsupported.contains("опоры") && m.campaign.materials()==materials-16
                && m.s.works.queue(8).size()==1,"Paid for unsupported work: "+unsupported);
        level.setBlock(foundation,Blocks.DIRT.defaultBlockState(),2);
        String secondPlan=Orders.execute(level,player,m,"plan ditch 107 164 2 4 0 1");
        test.assertTrue(m.s.works.queue(8).size()==2,"Second section missing: "+secondPlan+" · "+m.s.works.queue(8));
        var previous=ally.position();
        int slot=ally.getInventory().selected;
        for(int i=0;i<9;i++)if(ally.getInventory().getItem(i).is(Items.IRON_AXE))ally.getInventory().selected=i;
        ally.setPos(109.5,64,150.5);
        ally.setYRot(0);
        ally.setXRot((float)Math.toDegrees(Math.atan2(ally.getEyeY()-64,3)));
        var aimed=ally.pick(ally.blockInteractionRange(),1,false);
        test.assertTrue(aimed instanceof net.minecraft.world.phys.BlockHitResult b &&
                b.getBlockPos().equals(new BlockPos(109,63,153)),"No surface in reticle · "+aimed.getLocation());
        var work=m.s.works.workshop(ally,m);
        var focus=work.nearby().at(work.plots(),109,63,153);
        test.assertTrue(focus!=null && !focus.joined() && focus.allowed(),"Missing field interaction");
        String join="interact work 109 63 153 ";
        Orders.execute(level,ally,m,join+(focus.id()+1));
        test.assertTrue(!m.s.works.workshop(ally,m).nearby().at(work.plots(),109,63,153).joined(),
                "Changed work id silently picked the aimed section");
        String joined=Orders.execute(level,ally,m,join+focus.id());
        test.assertTrue(m.s.works.workshop(ally,m).nearby().at(work.plots(),109,63,153).joined(),
                "Failed to join the aimed work · "+joined);
        ally.setPos(previous);
        ally.getInventory().selected=slot;
        var manual=new ConstructionCrew();
        manual.hold("worker",40,true,()->2);
        manual.hold("worker",45,true,()->1);
        test.assertTrue(!manual.working("worker",46,1) && manual.working("worker",46,2)
                && !manual.working("worker",54,2),"Held input transferred to another section or never expired");
        manual.hold("worker",54,true,()->1);
        test.assertTrue(manual.working("worker",54,1),"Fresh labor did not select the new target");
        manual.hold("worker",55,false,()->1);
        test.assertTrue(!manual.working("worker",55,1),"Release failed to stop work");
        Orders.execute(level,player,m,"works crew 1");
        test.assertTrue(m.campaign.reserve()==reserve-1,"Builder was not hired");
        var online=java.util.List.of(new Campaign.Player(Match.id(player),104,153,true));
        for(int i=0;i<7200;i++) {
            m.s.works.tick(level,m);
            m.campaign.tick(online,java.util.List.of());
            if(i==120) {
                var line=m.s.works.queue(1).getFirst();
                test.assertTrue(line.contains("Груз "),"No loaded construction wagon: "+line);
                m.restore(m.bytes());
                test.assertTrue(m.campaign.materials()==materials-16-4,"Shipment charged twice");
            }
            if(i==1090)m.restore(m.bytes());
            if(m.s.works.queue(1).isEmpty())break;
        }
        test.assertTrue(FieldBlocks.part(level.getBlockState(new BlockPos(x,65,z)))==Blueprint.Material.TUBE,
                "Cannon was not built by crew: "+m.s.works.queue(1));
        test.assertTrue(level.getBlockState(new BlockPos(107,62,164)).is(Blocks.LADDER)
                && level.getBlockState(new BlockPos(107,63,164)).is(Blocks.LADDER)
                && FieldBlocks.part(level.getBlockState(new BlockPos(108,62,164)))==Blueprint.Material.SHORE,"No exit from deep trench");
        var junction=new BlockPos(108,64,165);
        test.assertTrue(FieldBlocks.part(level.getBlockState(junction))==Blueprint.Material.BAG,"Missing parapet");
        test.assertTrue(FieldBlocks.part(level.getBlockState(junction.east().north().below(2)))==Blueprint.Material.FIRE_STEP,
                "No firing step");
        var body=new net.minecraft.world.phys.AABB(109.2,63,164.2,109.8,64.8,164.8);
        test.assertTrue(level.noCollision(body),"Firing position does not fit a standing player");
        ally.setPos(109.5,63,164.5);
        var inside=Views.forPlayer(player,m).field().workshop().plots().stream()
                .filter(p->p.ready() && p.plan().covers(109,164)).findFirst().orElseThrow();
        test.assertTrue(inside.garrison().contains("Ally"),"Missing ally on the firing step: "+inside.garrison());
        ally.setPos(previous);
        test.assertTrue(Views.forPlayer(player,m).field().workshop().plots().stream()
                .noneMatch(p->p.garrison().contains("Ally")),"Departed ally still on guard");
        System.out.println("LB-GARRISON PASS enrolled ally entered and left trench");
        for(boolean raised:new boolean[]{false,true}) {
            var arrow=new net.minecraft.world.entity.projectile.Arrow(net.minecraft.world.entity.EntityType.ARROW,level);
            arrow.setPos(109.5,raised?64.52:63.52,raised?164.5:165.1);
            arrow.setDeltaMovement(0,0,2.6);
            arrow.setNoGravity(true);
            arrow.tick();
            test.assertTrue(raised?arrow.getZ()>167:arrow.getZ()<166.1,"Incorrect cover collision at "+arrow.position());
            arrow.discard();
        }
        System.out.println("LB-TRENCH PASS cover + firing step + live arrows");
        Orders.execute(level,player,m,"plan trench 108 163 3 4 0 1");
        for(int i=0;i<850 && !m.s.works.queue(1).isEmpty();i++) {
            m.s.works.tick(level,m);
            m.campaign.tick(online,java.util.List.of());
        }
        test.assertTrue(level.getBlockState(junction).isAir() && FieldBlocks.part(level.getBlockState(junction.east()))==Blueprint.Material.BAGS_LOW,
                "Crossing did not open just the shared section");
        Orders.execute(level,player,m,"plan trench 107 176 2 4 0 1");
        int removed=0;
        for(int i=0;i<650 && removed==0;i++) {
            m.s.works.tick(level,m);
            m.campaign.tick(online,java.util.List.of());
            for(int j=107;j<111;j++)if(level.getBlockState(new BlockPos(j,63,176)).isAir())removed++;
        }
        test.assertTrue(removed==1,"Expected one block to be dug before the other three");
        m.restore(m.bytes());
        Orders.execute(level,player,m,"works cancel");
        for(int j=107;j<111;j++)for(int y=62;y<64;y++)
            test.assertTrue(level.getBlockState(new BlockPos(j,y,176)).is(Blocks.DIRT),"Partial work did not roll back");
        test.assertTrue(m.s.works.queue(1).isEmpty(),"Cancelled site still queued");
        System.out.println("LB-STEPS PASS block-by-block + restore + undo");
        stakeControls(test,m,player,ally);
        Orders.execute(level,player,m,"works crew 0");
        test.assertTrue(m.campaign.workersHired()==0,"Builders stuck after recall");
        m.campaign.skipPreparation();
        m.campaign.tick(online,java.util.List.of());
        m.s.intel.record(Match.id(player),"range","Пехота",109,203,m.time());
        String order=Orders.execute(level,player,m,"fire 109 203 smoke 2 1");
        test.assertTrue(order.startsWith("Огневая задача"),"Failed to schedule battery: "+order);
        for(int i=0;i<75;i++){
            m.campaign.tick(online,java.util.List.of());
            m.s.works.tick(level,m);
            if(i==24) {
                test.assertTrue(m.s.works.siege.summary().endsWith("полёте 1"),"No shell in flight");
                m.s.works.clear();
                m.restore(m.bytes());
                var selected=m.s.works.workshop(player,m).guns().getFirst();
                test.assertTrue(selected.mission()>0 && selected.canCancel() && !selected.canFire() &&
                        selected.remaining()==1,"Lost mission on reload");
                Orders.execute(level,player,m,"fire cancel");
                Orders.execute(level,ally,m,"fire cancel "+selected.mission());
                test.assertTrue(m.s.works.workshop(player,m).guns().getFirst().mission()==selected.mission(),
                        "Cancelled without ID or with wrong authority");
                Orders.execute(level,player,m,"fire cancel "+selected.mission());
            }
        }
        test.assertTrue(m.s.works.siege.smoke(109,203),"Restored shell did not land");
        test.assertTrue(m.s.works.summary().contains("снаряды 5") && m.s.works.siege.report(m.time()).isEmpty(),
                "Duplicate shot, or cancellation lost");
        m.s.works.clear();
        System.out.println("LB-BUILD PASS authorization + payment + crew + restore + flight + smoke + cancellation");
        var first=new FieldWorks.Site(new Blueprint(Blueprint.Kind.GUN,109,153,0,1));
        var second=new FieldWorks.Site(new Blueprint(Blueprint.Kind.GUN,121,153,0,1));
        var pair=java.util.List.of(first,second);
        first.key=16;
        second.key=42;
        var siege=new Siege();
        var original=player.position();
        for(var site:pair) {
            site.complete=true;
            site.health=site.plan.kind().maxHealth;
            site.ammunition=6;
            player.setPos(site.plan.x()+2,64,site.plan.z());
            var reply=siege.execute(level,player,m,("fire 109 203 smoke 3 10 "+site.key).split(" "),pair);
            test.assertTrue(reply.startsWith("Огневая задача"),"Two guns: "+reply);
        }
        var card=siege.batteries(player,m,pair).guns().getFirst();
        test.assertTrue(card.id()==42 && card.remaining()==3 && card.mission()==2 && card.canCancel(),"Wrong selected card");
        for(int i=0;i<2;i++)siege.execute(level,player,m,("fire cancel "+card.mission()).split(" "),pair);
        var guns=siege.batteries(player,m,pair).guns();
        test.assertTrue(guns.getFirst().mission()==0 && guns.getLast().mission()==1 && guns.getLast().remaining()==3,
                "Cancellation moved between batteries");
        player.setPos(original);
        System.out.println("LB-SALVO PASS two batteries, mission ID, rights, repeat and remaining rounds");
    }

    private static void stakeControls(GameTestHelper test,Match m,FakePlayer player,FakePlayer other) {
        var world=test.getLevel();
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        var off=net.minecraft.world.InteractionHand.OFF_HAND;
        var held=player.getMainHandItem();
        var accessory=player.getOffhandItem();
        var previous=player.position();
        var ground=player.onGround();
        player.setItemInHand(hand,new ItemStack(Items.IRON_SHOVEL));
        player.setItemInHand(off,ItemStack.EMPTY);
        player.setOnGround(true);
        player.setShiftKeyDown(true);
        player.setPos(107.5,64,173.5);
        player.setYRot(0);
        player.setXRot((float)Math.toDegrees(Math.atan2(player.getEyeY()-64,3)));
        int balance=m.campaign.materials();
        String mark="works mark 107 63 176 ";
        String first=Orders.execute(world,player,m,mark+"0");
        var stake=Views.forPlayer(player,m).field().workshop().stake();
        test.assertTrue(stake!=null && stake.x()==107 && stake.z()==176,"First shovel hit: "+first);
        test.assertTrue(Views.forPlayer(other,m).field().workshop().stake()==null,"Another player's stake was shared");
        Orders.execute(world,player,m,mark+"0");
        Orders.execute(world,other,m,"works unmark "+stake.expires());
        m.restore(m.bytes());
        test.assertTrue(stake.equals(Views.forPlayer(player,m).field().workshop().stake())
                && world.getBlockState(new BlockPos(107,63,176)).is(Blocks.DIRT),"Repeat dug a trench or lost first marker");
        player.setPos(110.5,64,173.5);
        String finish="works mark 110 63 176 "+stake.expires();
        var barrier=new BlockPos(108,64,176);
        world.setBlock(barrier,Blocks.STONE.defaultBlockState(),2);
        Orders.execute(world,player,m,finish);
        test.assertTrue(m.s.works.queue(2).isEmpty() && stake.equals(m.s.works.workshop(player,m).stake()),
                "Blocked line lost first marker or was partially approved");
        world.setBlock(barrier,Blocks.AIR.defaultBlockState(),2);
        String approved=Orders.execute(world,player,m,finish);
        Orders.execute(world,player,m,finish);
        test.assertTrue(m.s.works.queue(2).size()==1 && m.s.works.workshop(player,m).stake()==null,"Bad line: "+approved);
        Orders.execute(world,player,m,"works cancel");
        m.campaign.tick(java.util.List.of(new Campaign.Player(Match.id(player),110,173,true)),java.util.List.of());
        player.setPos(107.5,64,173.5);
        Orders.execute(world,player,m,mark+"0");
        Orders.execute(world,player,m,"works unmark "+stake.expires());
        var next=m.s.works.workshop(player,m).stake();
        test.assertTrue(next!=null,"Obsolete cancellation removed newer stake");
        Orders.execute(world,player,m,"works unmark "+next.expires());
        test.assertTrue(m.s.works.workshop(player,m).stake()==null,"Cannot cancel stake");
        Orders.execute(world,player,m,mark+"0");
        String dug=Orders.execute(world,player,m,mark+m.s.works.workshop(player,m).stake().expires());
        test.assertTrue(world.getBlockState(new BlockPos(107,63,176)).is(Blocks.LADDER)
                && FieldBlocks.part(world.getBlockState(new BlockPos(108,62,176)))==Blueprint.Material.FIRE_STEP
                && world.getBlockState(new BlockPos(108,63,176)).isAir() && m.campaign.materials()==balance
                && m.s.works.queue(1).isEmpty(),"Short cover failed: "+dug);
        player.setShiftKeyDown(false);
        player.setOnGround(ground);
        player.setItemInHand(hand,held);
        player.setItemInHand(off,accessory);
        player.setPos(previous);
        System.out.println("LB-STAKE PASS real shovel aim + reload + obstacle + retry + crew + cancel + short cover");
    }

    private static void fieldUse(GameTestHelper test,Match m,FakePlayer player) {
        var world=test.getLevel();
        var station=ru.lastbahmut.maps.Workstations.all(m.map).stream().filter(s->s.id().equals("fort"))
                .findFirst().orElseThrow();
        var pos=new BlockPos(station.x(),station.y(),station.z());
        var old=world.getBlockState(pos);
        world.setBlock(pos,Blocks.BARREL.defaultBlockState(),2);
        var inv=player.getInventory();
        int slot=inv.selected;
        inv.selected=8;
        test.assertTrue(player.getMainHandItem().isEmpty(),"Need a free hand");
        player.setPos(pos.getX()-2.5,pos.getY(),pos.getZ()+.5);
        for(var item:inv.items)if(item.is(Items.ARROW))item.shrink(12);
        var quote=Views.forPlayer(player,m).field().workshop().nearby().arrows();
        test.assertTrue(quote!=null && quote.count()==12 && quote.depot()==0,"No local ammunition quote");
        String command=quote.command(station);
        int stock=m.campaign.arrows();
        for(var item:java.util.List.of(Items.SHIELD,Items.BREAD,Items.HONEY_BOTTLE,Items.CROSSBOW,Items.BOW,Items.PAPER)) {
            player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new ItemStack(item));
            test.assertTrue(FieldUse.busy(player),"Vanilla action lost for "+item);
            var click=new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(
                    player,net.minecraft.world.InteractionHand.MAIN_HAND,pos,
                    new net.minecraft.world.phys.BlockHitResult(pos.getCenter(),net.minecraft.core.Direction.WEST,pos,false));
            test.assertTrue(FieldUse.vanilla(click) && click.isCanceled() &&
                    click.getCancellationResult()==net.minecraft.world.InteractionResult.PASS,
                    "Use did not pass through to "+item);
            Orders.execute(world,player,m,command);
            test.assertTrue(m.campaign.arrows()==stock && inv.countItem(Items.ARROW)==52,"Busy hand spent arrows");
        }
        player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,ItemStack.EMPTY);
        inv.selected=slot;
        test.assertTrue(FieldUse.busy(player),"Crossbow lost priority");
        inv.selected=8;
        Orders.execute(world,player,m,command.replace(" 0 12"," 0 13"));
        player.setPos(pos.getX()-12,pos.getY(),pos.getZ()+.5);
        Orders.execute(world,player,m,command);
        test.assertTrue(m.campaign.arrows()==stock && inv.countItem(Items.ARROW)==52,"Wrong quantity or distant refill");
        player.setPos(pos.getX()-2.5,pos.getY(),pos.getZ()+.5);
        var obstacle=pos.offset(-1,0,0);
        var saved=world.getBlockState(obstacle);
        world.setBlock(obstacle,Blocks.STONE.defaultBlockState(),2);
        Orders.execute(world,player,m,command);
        test.assertTrue(m.campaign.arrows()==stock,"Refilled through a wall");
        world.setBlock(obstacle,saved,2);
        String reply=Orders.execute(world,player,m,command);
        Orders.execute(world,player,m,command);
        test.assertTrue(inv.countItem(Items.ARROW)==64 && m.campaign.arrows()==stock-12
                && Facilities.arrows(m,player)==null,"Ammunition transfer incorrect · "+reply);
        world.setBlock(pos,Blocks.SPRUCE_DOOR.defaultBlockState(),2);
        var door=new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(
                player,net.minecraft.world.InteractionHand.MAIN_HAND,pos,
                new net.minecraft.world.phys.BlockHitResult(pos.getCenter(),net.minecraft.core.Direction.WEST,pos,false));
        test.assertTrue(FieldUse.vanilla(door) && !door.isCanceled(),"Door interaction blocked");
        world.setBlock(pos,old,2);
        inv.selected=slot;
        System.out.println("LB-FIELD PASS hands + wall + range + quote + 12 arrows once");
    }

    private static void campaignServices(GameTestHelper test,Match m,FakePlayer officer,FakePlayer medic) {
        var world=test.getLevel();
        var home=m.map.spawn(true);
        var barracks=m.map.point("barracks");
        officer.setPos(home.x(),home.y(),home.z());
        medic.setPos(home.x(),home.y(),home.z());
        var id=Match.id(officer);
        var kit=m.s.team.get(id).kit;
        Orders.execute(world,officer,m,"kit archer");
        test.assertTrue(kit.equals(m.s.team.get(id).kit),"Kit changed away from barracks");
        String text=Orders.execute(world,officer,m,"station listen");
        test.assertTrue(text.contains("динамик"),"HQ receiver not working: "+text);
        Stations.update(world,m);
        test.assertTrue(Stations.hears(medic.getUUID(),"all"),"Wrong station audience");
        officer.setPos(barracks.x(),barracks.y(),barracks.z());
        int before=m.campaign.arrows();
        text=Orders.execute(world,officer,m,"kit archer");
        test.assertTrue(officer.getInventory().countItem(Items.CROSSBOW)==1
                && m.campaign.arrows()==before-64,"Missing or unpaid crossbow: "+text);
        fieldUse(test,m,officer);
        officer.setPos(barracks.x(),barracks.y(),barracks.z());
        Orders.execute(world,officer,m,"kit engineer");
        test.assertTrue(m.campaign.arrows()==before-12,"Exchange did not recover ammunition");
        Orders.execute(world,officer,m,"kit sapper");
        Orders.execute(world,officer,m,"kit engineer");
        Orders.execute(world,officer,m,"kit sapper");
        test.assertTrue(officer.getInventory().countItem(Items.FIRE_CHARGE)==1,"Stowed charge lost");
        for(var item:officer.getInventory().items) if(item.is(Items.FIRE_CHARGE))item.shrink(1);
        Orders.execute(world,officer,m,"kit engineer");
        Orders.execute(world,officer,m,"kit sapper");
        test.assertTrue(officer.getInventory().countItem(Items.FIRE_CHARGE)==0,"Spent charge reissued");
        m.s.team.get(id).basicKit=true;
        test.assertTrue("reserve".equals(m.s.team.get(id).role()),"Backup kit retained class privileges");
        m.s.team.get(id).basicKit=false;
        var pos=new BlockPos(109,79,180);
        var old=world.getBlockState(pos);
        m.s.terrain.bind(world);
        Battlefield.write(world,pos,Blocks.ANDESITE.defaultBlockState(),2);
        Participants.capture(officer,m.s.team.get(id));
        var saved=m.bytes();
        officer.getInventory().clearContent();
        Battlefield.detach(world);
        world.setBlock(pos,old,2);
        m.restore(saved);
        var member=m.s.team.get(id);
        test.assertTrue(Participants.reconcile(world,officer,member)
                && officer.getInventory().countItem(Items.IRON_SWORD)==1
                && officer.getInventory().countItem(Items.FIRE_CHARGE)==0,"Inventory did not match the journal");
        test.assertTrue(!Participants.reconcile(world,officer,member),"Inventory applied twice");
        m.s.terrain.reconcile(world);
        test.assertTrue(world.getBlockState(pos).is(Blocks.ANDESITE),"Block projection was not restored");
        m.s.terrain.prepare(m.map.width(),m.map.length(),true);
        m.s.terrain.reconcile(world);
        test.assertTrue(world.getBlockState(pos).equals(old),"Original terrain did not return");
        var view=Views.forPlayer(officer,m);
        var json=Match.JSON.toJson(view);
        test.assertTrue(!view.logistics().isEmpty() && !view.withdrawal().isEmpty()
            && Match.JSON.fromJson(json,Board.class).campaignId().equals(m.s.campaignId),"Incomplete command board");
        Stations.clear();
        System.out.println("LB-SERVICES PASS station + class exchange + ammunition + terrain replay + board");
    }

    private static Match winterParty(net.minecraft.server.level.ServerPlayer player,net.minecraft.server.level.ServerPlayer... others) {
        var m=new Match();
        var id=Match.id(player);
        m.s.leader=id;
        m.s.profile="long";
        m.map=BattleMap.load("long");
        m.s.mapVersion=m.map.version();
        m.s.team.put(id,new Match.Member("Commander"));
        for(var other:others)m.s.team.put(Match.id(other),new Match.Member(other.getGameProfile().getName()));
        for(var member:m.s.team.values())member.number=++m.s.nextMember;
        m.start();
        return m;
    }

    private static net.minecraft.server.level.ServerPlayer passenger(GameTestHelper test,String name) {
        var world=test.getLevel();
        // NeoForge's FakePlayer.startRiding always rejects mounts. Exercise the vanilla
        // server player and the ordinary packet listener, with no external connection.
        var profile=new GameProfile(UUID.randomUUID(),name);
        var player=new net.minecraft.server.level.ServerPlayer(world.getServer(),world,profile,
                net.minecraft.server.level.ClientInformation.createDefault()) {
            @Override public boolean isFakePlayer(){return true;}
        };
        player.connection=new net.minecraft.server.network.ServerGamePacketListenerImpl(world.getServer(),
                new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND),
                player,net.minecraft.server.network.CommonListenerCookie.createInitial(profile,false));
        return player;
    }

    private static void milling(GameTestHelper test) {
        var world=test.getLevel();
        var player=passenger(test,"Miller");
        var id=Match.id(player);
        var m=winterParty(player,passenger(test,"Assistant"));
        var c=m.campaign;
        c.skipPreparation();
        // Hold both flags with the same player and clear the transport corridor for this exercise.
        for(int index:new int[]{4,7}) {
            var flag=m.map.flags().get(index);
            var team=java.util.List.of(new Campaign.Player(id,flag.x(),flag.z(),true));
            for(int i=0;i<1900;i++) {
                if(i%20==0)for(var unit:c.units())if(!unit.human() && unit.z()<1400)c.killed(unit.id());
                c.tick(team,java.util.List.of());
            }
        }
        var stop=ru.lastbahmut.maps.Workstations.all(m.map).stream()
                .filter(s->s.id().equals("mill")).findFirst().orElseThrow();
        var at=new BlockPos(stop.x(),stop.y(),stop.z());
        world.getChunkAt(at);
        world.setBlock(at,MapBuilder.state(stop.tile()),2);
        world.addNewPlayer(player);
        Participants.enter(world,player,m,m.s.team.get(id));
        player.setPos(stop.x()+2.5,64,stop.z()+.5);
        var session=ru.lastbahmut.network.FacilityLink.start(player,m.s.campaignId,stop);
        var recipe=ru.lastbahmut.economy.Depot.Recipe.MILL;
        var grain=ru.lastbahmut.economy.Depot.Item.GRAIN;
        test.assertTrue(c.ready("mill") && c.logistics().deposit(0,java.util.Map.of(grain,80)),
                "Mill or stock unavailable");
        String base="facility "+session.token()+" ";
        String order=Orders.execute(world,player,m,base+"MILL 3 0 1 1");
        var party=java.util.List.of(new Campaign.Player(id,player.getX(),player.getZ(),true));
        c.tick(party,java.util.List.of());
        test.assertTrue(c.logistics().progress(recipe).reserved(),"No mill shift from the workbench: "+order);
        var choice=Facilities.ledger(m,player,stop,session.token()).entries().stream()
                .filter(row->row.id().startsWith("millcart_")).findFirst().orElseThrow();
        test.assertTrue(choice.lock().isEmpty(),"Dispatch locked: "+choice.lock());
        int reserve=c.reserve();
        player.setPos(stop.x()+9,64,stop.z()+.5);
        Orders.execute(world,player,m,base+choice.id());
        test.assertTrue(c.reserve()==reserve,"Left the mill and still hired a driver");
        player.setPos(stop.x()+2.5,64,stop.z()+.5);
        var hired=Orders.execute(world,player,m,base+choice.id());
        Orders.execute(world,player,m,base+choice.id());
        long wagon=c.logistics().progress(recipe).trip();
        test.assertTrue(wagon>0 && c.reserve()==reserve-1,"No advance collection or repeated hire: "+hired);
        m.restore(m.bytes());
        test.assertTrue(m.campaign.logistics().progress(recipe).trip()==wagon && m.campaign.reserve()==reserve-1,
                "No mill wagon after reload");
        Participants.leave(player);
        world.removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        System.out.println("LB-MILL-CART PASS physical station, 80 grain, range, driver, reload and repeat");
    }

    private static void cargoTransfer(GameTestHelper test) {
        var world=test.getLevel();
        var captain=passenger(test,"Captain");
        var deputy=passenger(test,"Deputy");
        var other=passenger(test,"Private");
        var m=winterParty(captain,deputy,other);
        m.s.deputy=Match.id(deputy);
        var c=m.campaign;
        var party=java.util.List.of(new Campaign.Player(Match.id(captain),500,100,true));
        c.skipPreparation();
        for(int i=0;i<20;i++)c.tick(party,java.util.List.of());
        int target=c.logistics().create(540,125,100);
        var dispatch=Orders.execute(world,captain,m,"withdraw move 0 "+target+" 180 2 bridge 6 food");
        test.assertTrue(c.withdrawal().active(),"No column: "+dispatch);
        for(int i=0;i<1800 && c.withdrawal().wagons().getFirst().boxes()==0;i++)c.tick(party,java.util.List.of());
        Orders.execute(world,captain,m,"withdraw send 1");
        for(int i=0;i<120;i++)c.tick(party,java.util.List.of());
        var first=c.withdrawal().wagons().getFirst();
        c.withdrawal().impact(first.x(),first.z(),3,c.ticks(),m::note);
        for(int i=0;i<800 && c.withdrawal().wagons().getLast().boxes()!=4;i++)c.tick(party,java.util.List.of());
        test.assertTrue(c.withdrawal().wagons().getLast().boxes()==4,"Second wagon did not load");
        Orders.execute(world,captain,m,"withdraw send 2");
        for(int i=0;i<20;i++)c.tick(party,java.util.List.of());
        var offers=Match.JSON.fromJson(Views.forPlayer(deputy,m).withdrawal(),
                ru.lastbahmut.evacuation.Withdrawal.Panel.class).transfers();
        test.assertTrue(offers.size()==1,"No eligible passing wagon: "+offers);
        String action="withdraw "+offers.getFirst().command();
        var rejection=Orders.execute(world,other,m,action);
        test.assertTrue(rejection.contains("ведущему"),"Private moved cargo: "+rejection);
        var approval=Orders.execute(world,deputy,m,action);
        test.assertTrue(approval.contains("заберёт") && !Orders.execute(world,captain,m,action).contains("заберёт")
                && c.withdrawal().wagons().getFirst().boxes()==1,"Transfer repeated or instant: "+approval);
        for(int i=0;i<20;i++)c.tick(party,java.util.List.of());
        m.restore(m.bytes());
        c=m.campaign;
        test.assertTrue(!Orders.execute(world,deputy,m,action).contains("заберёт"),"Replayed after reload");
        for(int i=0;i<600 && c.withdrawal().wagons().getFirst().boxes()!=0;i++)c.tick(party,java.util.List.of());
        test.assertTrue(c.withdrawal().wagons().getFirst().boxes()==0 && c.withdrawal().wagons().getLast().boxes()==5,
                "Cargo did not change wagons once");
        for(int i=0;i<1500 && c.withdrawal().wagons().size()>1;i++)c.tick(party,java.util.List.of());
        test.assertTrue(c.logistics().store(target).goods().getOrDefault(ru.lastbahmut.economy.Depot.Item.FOOD,0)==150,
                "Moved cargo missing or duplicated");
        System.out.println("LB-TRANSFER PASS deputy, denied replay, physical handoff after reload, 150 rations received");
        var actor=Match.id(deputy);
        var base="withdraw base "+target+" 0 90 0";
        if(c.withdrawal().active()) {
            test.assertTrue(Orders.execute(world,deputy,m,base).contains("действующий приказ") &&
                    c.withdrawal().preview(actor,c.ticks())==null,"Preview while tow in progress");
            for(int i=0;i<3600 && c.withdrawal().active();i++)c.tick(party,java.util.List.of());
        }
        var text=Orders.execute(world,deputy,m,base);
        var quote=c.withdrawal().preview(actor,c.ticks());
        test.assertTrue(quote!=null && c.logistics().open(target) && c.withdrawal().preview(Match.id(captain),c.ticks())==null,
                "Non-personal or instant closure: "+text);
        Orders.execute(world,captain,m,"withdraw "+quote.confirm());
        Orders.execute(world,deputy,m,"withdraw "+quote.dismiss());
        Orders.execute(world,deputy,m,"withdraw "+quote.confirm());
        test.assertTrue(c.logistics().open(target),"Wrong participant or withdrawn quote closed a base");
        Orders.execute(world,deputy,m,base);
        var stale=c.withdrawal().preview(actor,c.ticks());
        c.disconnected(actor);
        Orders.execute(world,deputy,m,"withdraw "+stale.confirm());
        test.assertTrue(c.logistics().open(target),"Pre-disconnect quote was valid");
        Orders.execute(world,deputy,m,base);
        var last=c.withdrawal().preview(actor,c.ticks());
        var close="withdraw "+last.confirm();
        var result=Orders.execute(world,deputy,m,close);
        test.assertTrue(!c.logistics().open(target) && Orders.execute(world,deputy,m,close).contains("Нет вашего"),
                "No single-use departure: "+result);
        System.out.println("LB-BASE PASS separate preview, authority, dismissal, disconnect, confirmation, replay");
    }

    private static void westernGun(GameTestHelper test) {
        var world=test.getLevel();
        var player=passenger(test,"Yard");
        var id=Match.id(player);
        var m=winterParty(player,passenger(test,"Reserve"));
        var c=m.campaign;
        var flag=m.map.flags().get(25);
        var gun=m.map.point("gunWest");
        var barrel=new BlockPos(gun.x(),66,gun.z());
        var latch=barrel.offset(3,-1,0);
        buildArea(world,m,390,405,4192,4208);
        test.assertTrue(world.getBlockState(barrel).is(Blocks.IRON_BLOCK) && !world.getBlockState(latch).isAir()
                && Recon.landmark(m,barrel)!=null,"Missing original western battery");
        c.skipPreparation();
        player.setPos(flag.x(),64,flag.z());
        m.s.team.get(id).kit="engineer";
        var post=java.util.List.of(new Campaign.Player(id,flag.x(),flag.z(),true));
        for(int i=0;i<1700;i++) {
            if(i%20==0)for(var unit:c.units())if(!unit.human() && Math.hypot(unit.x()-flag.x(),unit.z()-flag.z())<25)
                c.killed(unit.id());
            if(i==1400)Orders.execute(world,player,m,"inspect");
            c.tick(post,java.util.List.of());
        }
        test.assertTrue(c.spoils().checked(25),"Yard not inspected");
        player.setPos(gun.x()+5,64,gun.z());
        var near=java.util.List.of(new Campaign.Player(id,player.getX(),player.getZ(),true));
        c.tick(near,java.util.List.of());
        m.s.team.get(id).kit="archer";
        Orders.execute(world,player,m,"yard disable");
        test.assertTrue(Views.forPlayer(player,m).field().yard().offer()==0,"Wrong class got an offer");
        m.s.team.get(id).kit="engineer";
        String answer=Orders.execute(world,player,m,"yard disable");
        var proposal=Views.forPlayer(player,m).field().yard();
        test.assertTrue(proposal.disable() && !proposal.haul() && proposal.offer()>0,"Yard controls: "+answer);
        String confirm="yard confirm "+proposal.offer();
        Orders.execute(world,player,m,confirm);
        test.assertTrue(Orders.execute(world,player,m,confirm).contains("изменён"),"Confirmed twice");
        for(int i=0;i<240;i++) {
            if(i==118) {
                m.restore(m.bytes());
                c=m.campaign;
            }
            test.assertTrue(!c.yardGunRemoved(),"Gun gone early");
            c.spoils().gunCrew(actor->actor.equals(id) && Orders.yardEngineer(m,player));
            c.tick(near,java.util.List.of());
        }
        test.assertTrue(c.yardGunRemoved() && !c.enemyFireReady(),"Lost progress on gun");
        m.restore(m.bytes());
        m.s.terrain.bind(world);
        try {
            m.s.terrain.reconcile(world);
            test.assertTrue(m.s.works.siege.projectYard(world,m),"Partial projection of gun");
            test.assertTrue(world.getBlockState(barrel).isAir() && world.getBlockState(latch).isAir()
                    && world.getBlockState(barrel.below(3)).is(Blocks.SPRUCE_PLANKS)
                    && world.getBlockState(new BlockPos(395,64,4200)).is(Blocks.BROWN_CARPET),
                    "Gun, adjacent chunk or platform diverged");
            test.assertTrue(Recon.landmark(m,barrel)==null &&
                    Recon.landmark(m,new BlockPos(612,66,4200))!=null,"Invalid battery spotting");
            var snapshot=m.bytes();
            Battlefield.detach(world);
            world.setBlock(barrel,Blocks.IRON_BLOCK.defaultBlockState(),2);
            m.restore(snapshot);
            m.s.terrain.bind(world);
            m.s.terrain.reconcile(world);
            test.assertTrue(world.getBlockState(barrel).isAir(),"Reload resurrected the gun");
        } finally { Battlefield.detach(world); }
        System.out.println("LB-YARD PASS class, preview, duplicate, 240 ticks, two chunks, contacts and replay");
    }

    private static void tower(GameTestHelper test) {
        var world=test.getLevel();
        var foot=passenger(test,"Tower");
        var id=Match.id(foot);
        var m=new Match();
        m.s.profile="normal";
        m.map=BattleMap.load(m.s.profile);
        m.s.mapVersion=m.map.version();
        m.s.leader=id;
        m.s.team.put(id,new Match.Member("Tower"));
        m.s.team.put(UUID.randomUUID().toString(),new Match.Member("Rear"));
        for(var member:m.s.team.values())member.number=++m.s.nextMember;
        m.start();
        var c=m.campaign;
        var tower=m.map.point("mob2");
        int x=tower.x(),z=tower.z();
        var plan=ru.lastbahmut.maps.MapPlan.forMap(m.map);
        for(int cx=(x-5)>>4;cx<=(x+5)>>4;cx++)for(int cz=(z-5)>>4;cz<=(z+5)>>4;cz++) {
            world.getChunk(cx,cz);
            for(var f:plan.chunk(cx,cz)) {
                var state=MapBuilder.material(m.map,f);
                for(int y=Math.max(63,f.y());y<Math.min(74,f.y()+f.dy());y++)
                    for(int u=Math.max(x-5,f.x());u<Math.min(x+6,f.x()+f.dx());u++)
                        for(int v=Math.max(z-5,f.z());v<Math.min(z+6,f.z()+f.dz());v++)
                            world.setBlock(new BlockPos(u,y,v),state,2);
            }
        }
        world.addNewPlayer(foot);
        Participants.enter(world,foot,m,m.s.team.get(id));
        c.skipPreparation();
        for(var u:c.units())if(!u.human())c.killed(u.id());
        c.magnetAccess((point,px,pz,player,unit)->m.actors.inChamber(world,c,point,px,pz,player,unit));
        Runnable tick=()->c.tick(java.util.List.of(new Campaign.Player(id,foot.getX(),foot.getZ(),true)),java.util.List.of());
        for(var at:new double[][]{{3.5,64.5,-1.7},{1.5,70,0.5},{.5,64,-3.5}}) {
            foot.setPos(x+at[0],at[1],z+at[2]);
            tick.run();
            var view=Views.forPlayer(foot,m).field().capture();
            test.assertTrue(view!=null && view.magnet() && view.progress()==0 && view.action().contains("нижнем"),
                    "Tower progress from outside the room: "+view);
        }
        foot.setPos(x+.5,64,z-1.5);
        for(int i=1;i<=599;i++)tick.run();
        var view=Views.forPlayer(foot,m).field().capture();
        test.assertTrue(view!=null && view.title().contains("Башня") && view.action().contains("Удерживайте")
                && view.progress()==599 && view.total()==600,"Wrong lodestone capture status: "+view);
        tick.run();
        test.assertTrue(c.objectives().stream().anyMatch(o->o.id().equals("mob2") && o.disabled()) && !c.finished(),
                "Tower did not fall after 30 seconds or ended the match alone");
        Participants.leave(foot);
        world.removePlayerImmediately(foot,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        System.out.println("LB-TOWER PASS generated stairs, roof and door excluded, 600 ticks inside the tower");
    }

    private static void rally(GameTestHelper test) {
        var world=test.getLevel();
        var directory=world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("lb-rally-"+UUID.randomUUID());
        var leader=passenger(test,"Rally");
        var id=Match.id(leader);
        var m=new Match();
        m.attach(world,directory);
        m.s.profile="blitz";
        m.s.difficulty=0;
        m.map=BattleMap.load(m.s.profile);
        m.s.mapVersion=m.map.version();
        m.s.leader=id;
        m.s.team.put(id,new Match.Member("Rally"));
        m.s.team.get(id).number=++m.s.nextMember;
        for(int i=1;i<6;i++) {
            var member=new Match.Member("Rally"+i);
            member.number=++m.s.nextMember;
            m.s.team.put(UUID.randomUUID().toString(),member);
        }
        m.start();
        m.checkpoint();
        var c=m.campaign;
        var matchId=m.s.campaignId;
        int reserve=c.reserve();
        c.skipPreparation();
        var actor=java.util.List.of(new Campaign.Player(id,250,50,false));
        c.tick(actor,java.util.List.of());
        // A six-player replacement load cannot unload at the small bunker.
        c.commanders(id,"");
        c.withdraw(id,new String[]{"withdraw","base","0","2","10","0"});
        var quote=c.withdrawal().preview(id,c.ticks());
        test.assertTrue(quote!=null && c.logistics().open(0),"Preview closed the warehouse or was missing");
        var redirect=c.withdraw(id,("withdraw "+quote.confirm()).split(" "));
        test.assertTrue(!c.logistics().open(0) && !c.withdrawal().active(),"No redirection: "+redirect);
        for(var unit:c.units())c.killed(unit.id());
        while(c.reserve()>0)test.assertTrue(c.respawn(),"No reserve spending before rally");
        m.s.team.values().forEach(member->member.respawn=20);
        leader.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        var players=java.util.List.of(leader);
        MatchServer.checkExhaustion(m,players);
        test.assertTrue(!m.s.stalled && !c.finished(),"Loss of reserve triggered a premature stalemate");
        for(int i=0;i<ru.lastbahmut.medical.MedicalStation.DOWN_TICKS;i++)c.tick(actor,java.util.List.of());
        var away=m.s.team.values().stream().skip(1).findFirst().orElseThrow();
        away.respawn=0;
        MatchServer.checkExhaustion(m,players);
        test.assertTrue(!m.s.stalled,"Ignored a disconnected combatant");
        away.respawn=1;
        MatchServer.checkExhaustion(m,players);
        test.assertTrue(m.s.paused && m.s.stalled && c.paused() && !c.finished(),
                "No recovery choice after losing the last supply route: "+c.status());
        var saved=new Match();
        saved.attach(world,directory);
        test.assertTrue(saved.s.stalled && saved.s.paused && saved.campaign.reserve()==0,"Stalemate not durable");
        String message=Orders.execute(world,leader,saved,"recover");
        test.assertTrue(saved.active() && !saved.s.stalled && saved.s.paused && !saved.s.campaignId.equals(matchId)
                && saved.campaign.reserve()==reserve && saved.time()==0 && saved.s.team.get(id).respawn==0,
                "Rally did not recover the playable checkpoint: "+message);
        Orders.execute(world,leader,saved,"pause off");
        saved.checkpoint();
        var loaded=new Match();
        loaded.attach(world,directory);
        test.assertTrue(loaded.active() && !loaded.s.paused && loaded.campaign.reserve()==reserve
                && saved.s.campaignId.equals(loaded.s.campaignId),"Stopped state returned on reload");
        Battlefield.detach(world);
        System.out.println("LB-RALLY PASS zero reserve, lost supply, saved deadlock, playable checkpoint and resume");
    }

    private static void truce(GameTestHelper test) {
        var world=test.getLevel();
        var a=passenger(test,"TruceA");
        var b=passenger(test,"TruceB");
        var m=winterParty(a,b);
        String id=Match.id(a),other=Match.id(b);
        a.setPos(500.5,64,100.5);
        b.setPos(500.5,64,100.5);
        var board=Views.forPlayer(b,m);
        test.assertTrue(board.field().operation()!=null && !board.field().canOpenFront()
                && board.field().directions().size()==3,"Missing shared briefing");
        Orders.execute(world,b,m,"advance 0");
        test.assertTrue(m.campaign.operation(id).target().index()==4,"Member overrode the commander");
        Orders.execute(world,a,m,"advance 2");
        Orders.execute(world,b,m,"duty 2");
        Orders.execute(world,a,m,"duty 2");
        test.assertTrue(m.campaign.operation(other).duty()==2 && m.campaign.operation(id).duty()==0,
                "Same duty issued twice");
        var plan=Views.forPlayer(b,m).field().operation();
        var joined=Views.arrival(Views.forPlayer(b,m));
        test.assertTrue(joined.contains(plan.target().title()) && joined.contains(plan.duties().get(1))
                && Views.arrival(Views.forPlayer(a,m)).contains("Свободно"),
                "Arrival ignored the returning player's duty: "+joined);
        var done=Board.done(plan.target().index(),plan.duty(),plan.duties());
        Orders.execute(world,a,m,done);
        Orders.execute(world,b,m,Board.done(4,plan.duty(),plan.duties()));
        Orders.execute(world,b,m,done+" extra");
        test.assertTrue(Views.forPlayer(a,m).signals().isEmpty(),"Accepted stale duty");
        Orders.execute(world,b,m,done);
        var again=Orders.issue(world,b,m,done);
        var received=Views.forPlayer(a,m);
        test.assertTrue(again.key().equals("signal.refused") && !m.campaign.operation(other).ready()
                && received.signals().size()==1 && received.signals().getFirst().targetId()==plan.duty()
                && received.signals().getFirst().sender().equals("TruceB")
                && received.marks().stream().anyMatch(mark->mark.kind().equals("pin")
                && mark.labelKey().equals("lastbahmut.04.signal.done")),"Duty report missing or changed readiness");
        System.out.println("LB-DUTY PASS assigned only + stale plan + ally marker + throttle");
        Orders.execute(world,a,m,"muster yes");
        Orders.execute(world,b,m,"muster yes");
        test.assertTrue(m.campaign.operation(id).countdown()==10,"No shared countdown");
        Orders.execute(world,b,m,"muster no");
        test.assertTrue(m.campaign.operation(id).countdown()==0,"Countdown not cancelled");
        Orders.execute(world,a,m,"pause on");
        MatchServer.holdPosition(m,b);
        b.setPos(501,64,419);
        MatchServer.holdPosition(m,b);
        test.assertTrue(b.getZ()==100.5 && MatchServer.blockedUse(m,b,new ItemStack(Items.BOW)),
                "Walking or shooting during a break");
        Orders.execute(world,a,m,"pause off");
        a.setPos(500.5,64,500);
        TruceLine.check(world,m,a);
        test.assertTrue(a.getZ()<500,"Walked into disputed ground");
        Orders.execute(world,a,m,"recruit 3");
        long squad=m.campaign.squads(id).getFirst();
        readyRide(m,a,"ride squad "+squad+" -1");
        var ride=Orders.execute(world,a,m,"ride squad "+squad+" -1");
        test.assertTrue(m.s.transport.aboard(a) && TransportService.view(m,a).destinationZ()<500
                && TransportService.view(m,a).guards()==3,"Protected ride outside the truce: "+ride);
        m.restore(m.bytes());
        test.assertTrue(TransportService.view(m,a).guards()==3,"Lost the second player's ride during reload");
        a.setPos(500.5,65,501);
        TruceLine.check(world,m,a);
        test.assertTrue(!m.s.transport.aboard(a) && a.getZ()<500,"Mounted player crossed the line");
        var wound=m.s.team.get(other).injury;
        wound.care=new ru.lastbahmut.medical.FieldCare();
        wound.care.begin(id,true,false);
        for(int i=0;i<60;i++)wound.care.tick(600,true);
        test.assertTrue(wound.care.carry(id),"Cannot take stretcher");
        wound.anchor(a);
        m.s.team.get(other).down=9600;
        a.setPos(500.5,64,4890);
        TruceLine.check(world,m,a);
        test.assertTrue(a.getZ()<500 && wound.z==a.getZ() && id.equals(wound.care.lead()),
                "Truce crossing dropped the patient or separated it from the bearer");
        m.restore(m.bytes());
        a.setPos(500.5,64,4920);
        TruceLine.check(world,m,a);
        test.assertTrue(a.getZ()<500 && m.campaign.operation(other).duty()==2,"Invalid re-entry after save");
        test.assertTrue(Medics.evacuating(m),"Restored player stretcher missing from campaign");
        m.campaign.stretcher(Medics.evacuating(m));
        m.campaign.skipPreparation();
        m.campaign.tick(java.util.List.of(new Campaign.Player(id,500,100,true)),java.util.List.of());
        a.setPos(500.5,64,750);
        TruceLine.check(world,m,a);
        test.assertTrue(a.getZ()==750,"Truce still enforced after signal");
        var point=new ru.lastbahmut.front.Front.Point("test",500,681,true,-1);
        var at=new BlockPos(500,64,681);
        world.setBlock(at,Blocks.LODESTONE.defaultBlockState(),2);
        for(int y:new int[]{60,64,70}) {
            a.setPos(500.5,y,678.5);
            test.assertTrue(Actors.inChamber(world,point,a)==(y==64),"Invalid capture floor "+y);
        }
        a.setPos(500.5,64,678.5);
        world.setBlock(at.north(),Blocks.STONE.defaultBlockState(),2);
        world.setBlock(at.north().above(),Blocks.STONE.defaultBlockState(),2);
        test.assertTrue(!Actors.inChamber(world,point,a),"Captured through a wall");
        for(var block:java.util.List.of(at,at.north(),at.north().above()))
            world.setBlock(block,Blocks.AIR.defaultBlockState(),2);
        b.setPos(500.5,64,412.5);
        Orders.execute(world,a,m,"pause on");
        for(int i=1;i<60;i++)MatchServer.succession(m,java.util.List.of(b));
        test.assertTrue(m.s.leader.equals(id),"Break transferred command without grace period");
        MatchServer.succession(m,java.util.List.of(b));
        Orders.execute(world,b,m,"pause off");
        test.assertTrue(m.s.leader.equals(other) && !m.s.paused,"Frozen after the leader logged off away from HQ");
        Orders.execute(world,b,m,"pause on");
        m.s.stalled=true;
        test.assertTrue(Views.forPlayer(b,m).field().stalled(),"No recovery controls in deadlock");
        Orders.execute(world,b,m,"close");
        test.assertTrue(m.s.phase==Match.Phase.FINISHED && m.s.stopped && !m.campaign.finished(),"Deadlock awarded victory");
        System.out.println("LB-TRUCE PASS shared plan + countdown + travel + re-entry + chamber");
    }

    private static void hamlet(GameTestHelper test) {
        var world=test.getLevel();
        var chief=passenger(test,"HamletChief");
        var loader=passenger(test,"HamletLoader");
        var m=winterParty(chief,loader);
        chief.setPos(500.5,64,100.5);
        loader.setPos(450.5,64,419.5);
        int reserve=m.campaign.reserve();
        world.getChunk(447>>4,419>>4);
        world.getChunk(450>>4,419>>4);
        var nearGate=java.util.List.of(chief,loader);
        m.s.hamlet.project(world,nearGate,true);
        m.s.hamlet.project(world,nearGate,true);
        for(String tag:java.util.List.of("lb.hamlet.duty","lb.hamlet.report")) {
            int found=0;
            for(var entity:world.getAllEntities())if(entity.isAlive() && entity.getTags().contains(tag)) {
                if(tag.endsWith("duty"))test.assertTrue(entity.getX()<497 && entity.getPose()==net.minecraft.world.entity.Pose.STANDING,
                        "Greeter obstructed the carriageway");
                else test.assertTrue(entity instanceof net.minecraft.world.entity.Display.ItemDisplay
                        && entity.getY()>CommandDesk.TABLE.getY()+1,"Missing report above the table");
                found++;
            }
            test.assertTrue(found==1,"Missing or duplicated "+tag+" at the fort");
        }
        var cab=readyRide(m,chief,"ride front -1");
        test.assertTrue(cab.enabled() && cab.destinationX()==500 && cab.destinationZ()==410,"No ride to the turn");
        String boarded=Orders.execute(world,chief,m,cab.action());
        test.assertTrue(TransportService.mounted(chief),"Could not board the preparation wagon: "+boarded);
        Orders.execute(world,chief,m,"ride leave");
        test.assertTrue(!TransportService.mounted(chief),"No safe exit before departure");
        m.s.hamlet.project(world,nearGate,false);
        for(var entity:world.getAllEntities())if(entity.isAlive())
            test.assertTrue(!entity.getTags().contains("lb.hamlet.duty") && !entity.getTags().contains("lb.hamlet.report"),
                    "Opening staff remained after the signal");
        Orders.execute(world,chief,m,"hamlet 0 FIRST");
        test.assertTrue(m.s.hamlet.view(m,chief).aboard()==0,"Loaded from headquarters");
        var wall=new net.minecraft.core.BlockPos(452,65,419);
        var original=world.getBlockState(wall);
        loader.setPos(454.5,64,419.5);
        try {
            world.setBlockAndUpdate(wall,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            Orders.execute(world,loader,m,"hamlet 0 GRAIN");
            test.assertTrue(m.s.hamlet.view(m,loader).aboard()==0,"Loaded through a wall");
        } finally {
            world.setBlockAndUpdate(wall,original);
            loader.setPos(450.5,64,419.5);
        }
        Orders.execute(world,loader,m,"hamlet 0 GRAIN");
        Orders.execute(world,loader,m,"hamlet 0 GRAIN");
        var board=Views.forPlayer(chief,m);
        test.assertTrue(board.field().hamlet().aboard()==8 && board.field().hamlet().version()==1,
                "Crew choice lost or replayed");
        Orders.execute(world,loader,m,"hamlet 1 help");
        m.s.hamlet.project(world,java.util.List.of(loader),true);
        m.restore(m.bytes());
        test.assertTrue(m.s.hamlet.view(m,loader).aboard()==8 && m.campaign.reserve()==reserve-1,
                "Hamlet reloaded with duplicated cargo or a missing driver");
        m.s.hamlet.project(world,java.util.List.of(loader),true);
        Orders.execute(world,loader,m,"hamlet 2 cancel");
        test.assertTrue(m.s.hamlet.view(m,chief).waiting()==15 && m.campaign.reserve()==reserve,
                "Sergeant retained the driver or cargo");
        m.s.hamlet.clear();
        System.out.println("LB-HAMLET PASS orders + projection + reload + cancellation");
    }

    private static void buildArea(net.minecraft.server.level.ServerLevel world,Match m,int x0,int x1,int z0,int z1) {
        var plan=ru.lastbahmut.maps.MapPlan.forMap(m.map);
        for(int cx=x0>>4;cx<=x1>>4;cx++)for(int cz=z0>>4;cz<=z1>>4;cz++)
            for(var f:plan.chunk(cx,cz)) {
                var state=MapBuilder.material(m.map,f);
                for(int y=Math.max(63,f.y());y<Math.min(76,f.y()+f.dy());y++)
                    for(int x=Math.max(x0,f.x());x<Math.min(x1+1,f.x()+f.dx());x++)
                        for(int z=Math.max(z0,f.z());z<Math.min(z1+1,f.z()+f.dz());z++)
                            world.setBlock(new BlockPos(x,y,z),state,2);
            }
    }

    private static void passOptics(GameTestHelper test) {
        var world=test.getLevel();
        var p=passenger(test,"PassScout");
        var m=winterParty(p);
        var id=Match.id(p);
        m.s.team.get(id).kit="scout";
        var tower=m.map.point("passWest");
        buildArea(world,m,tower.x()-4,tower.x()+4,tower.z()-13,tower.z()+4);
        // The middle column is the open door. Aim at masonry on the right.
        p.setPos(tower.x()+2.5,64,tower.z()-11.5);
        p.setYRot(0);
        p.setXRot(-4);
        p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.SPYGLASS));
        p.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        m.campaign.skipPreparation();
        var scout=java.util.List.of(new Campaign.Player(id,p.getX(),p.getZ(),true));
        var hit=p.pick(40,1,false);
        test.assertTrue(hit instanceof net.minecraft.world.phys.BlockHitResult h &&
                h.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && h.getBlockPos().getZ()==tower.z()-3,
                "Not looking at tower masonry: "+hit.getLocation());
        var cover=new BlockPos(p.getBlockX(),65,tower.z()-9);
        world.setBlock(cover,Blocks.STONE.defaultBlockState(),2);
        world.setBlock(cover.above(),Blocks.STONE.defaultBlockState(),2);
        for(int i=-79;i<=45;i++) {
            if(i==-39) {
                test.assertTrue(m.s.intel.latest(id,m.time())==null,"Marked tower through cover");
                world.setBlock(cover,Blocks.AIR.defaultBlockState(),2);
                world.setBlock(cover.above(),Blocks.AIR.defaultBlockState(),2);
                m.campaign.shellDamage((x,z)->false,(x,z)->Math.abs(z-(tower.z()-7))<2);
            }
            if(i==1) {
                test.assertTrue(m.s.intel.latest(id,m.time())==null,"Marked tower through smoke");
                m.campaign.shellDamage((x,z)->false,(x,z)->false);
            }
            m.campaign.tick(scout,java.util.List.of());
            Recon.tick(world,m,java.util.List.of(p));
            if(i==39)test.assertTrue(m.s.intel.latest(id,m.time())==null,"Tower identified too early");
        }
        var mark=m.s.intel.latest(id,m.time());
        test.assertTrue(mark!=null && mark.target().equals("site:passWest") && mark.label().equals("Башня перевала")
                && mark.x()==tower.x() && mark.z()==tower.z(),"No private tower mark from spyglass: "+mark);
        p.stopUsingItem();
        Recon.clear(m);
        System.out.println("LB-OPTICS PASS cover + smoke + west tower + spyglass + private mark");
    }

    private static void hospitalGate(GameTestHelper test) {
        var world=test.getLevel();
        var foot=passenger(test,"Courtyard");
        var m=winterParty(foot);
        var party=java.util.List.of(foot);
        var gate=ru.lastbahmut.maps.CityCourtyard.GATE;
        var pad=ru.lastbahmut.maps.CityCourtyard.PAD;
        var pos=new BlockPos(gate.x(),gate.y(),gate.z());
        buildArea(world,m,413,500,3160,3168);
        var closed=world.getBlockState(pos);
        test.assertTrue(!closed.isAir() && !m.campaign.navigation().free(gate.x()+.5,gate.z()+.5),"Missing physical gate");
        foot.setPos(gate.x()+1.5,64,gate.z()+.5);
        m.campaign.skipPreparation();
        m.campaign.tick(java.util.List.of(new Campaign.Player(Match.id(foot),foot.getX(),foot.getZ(),true)),java.util.List.of());
        m.s.terrain.bind(world);
        m.s.transport.update(world,m,party);
        test.assertTrue(!m.s.transport.cityGateOpen(),"Gate opened from outside");
        foot.setPos(pad.x()+.5,64,pad.z()+.5);
        Orders.execute(world,foot,m,"pause on");
        m.s.transport.update(world,m,party);
        test.assertTrue(!m.s.transport.cityGateOpen(),"Gate opened on pause");
        Orders.execute(world,foot,m,"pause off");
        m.s.transport.update(world,m,party);
        test.assertTrue(m.s.transport.cityGateOpen() && world.getBlockState(pos).isAir()
                && m.campaign.navigation().free(gate.x()+.5,gate.z()+.5),"Gate did not open from the courtyard");
        var saved=m.bytes();
        Battlefield.detach(world);
        world.setBlock(pos,closed,2);
        m.restore(saved);
        m.s.terrain.reconcile(world);
        test.assertTrue(m.s.transport.cityGateOpen() && world.getBlockState(pos).isAir()
                && m.campaign.navigation().free(gate.x()+.5,gate.z()+.5),"Gate did not survive reload");
        test.assertTrue(Views.forPlayer(foot,m).marks().stream().anyMatch(a->a.kind().equals("courtyard")
                && a.label().contains("открыт")),"No gate notice");
        System.out.println("LB-COURTYARD PASS closed outside + inside pad + pause + reload");
    }

    /** Poll the same read-only preview while the terrain search yields between slices. */
    private static ru.lastbahmut.api.TransportView.Option readyRide(Match m,
            net.minecraft.server.level.ServerPlayer rider,String action) {
        // Each read yields on wall-clock time as well as node count. A busy host may
        // need more slices. Never accept a disabled entry or spend a seat while waiting.
        final int maxPolls=256;
        var options=TransportService.view(m,rider).options();
        for(int poll=1;poll<=maxPolls;poll++) {
            for(var option:options) if(option.enabled() && option.action().startsWith(action))return option;
            if(poll==maxPolls)break;
            m.campaign.navigation().advance();
            options=TransportService.view(m,rider).options();
        }
        throw new IllegalStateException("No enabled "+action+" at "+rider.position()+" after "+maxPolls+" polls: "+options);
    }

    private static void winterTrip(GameTestHelper test) {
        var world=test.getLevel();
        var player=passenger(test,"Passenger");
        var m=winterParty(player);
        var id=Match.id(player);
        var party=java.util.List.<net.minecraft.server.level.ServerPlayer>of(player);
        // Build the actual gate, road surface and obstacles along the route in the disposable world.
        for(int x=489;x<=511;x++)for(int z=90;z<=708;z++) {
            world.setBlock(new BlockPos(x,63,z),Blocks.SNOW_BLOCK.defaultBlockState(),2);
            for(int y=64;y<=67;y++)world.setBlock(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState(),2);
        }
        var plan=ru.lastbahmut.maps.MapPlan.forMap(m.map);
        for(int cx=489>>4;cx<=511>>4;cx++)for(int cz=90>>4;cz<=708>>4;cz++)
            for(var f:plan.chunk(cx,cz)) {
                var state=MapBuilder.material(m.map,f);
                for(int y=Math.max(63,f.y());y<Math.min(68,f.y()+f.dy());y++)
                    for(int x=Math.max(489,f.x());x<Math.min(512,f.x()+f.dx());x++)
                        for(int z=Math.max(90,f.z());z<Math.min(709,f.z()+f.dz());z++)
                            world.setBlock(new BlockPos(x,y,z),state,2);
            }
        truce(test);
        tower(test);
        westernGun(test);
        cargoTransfer(test);
        milling(test);
        rally(test);
        hamlet(test);
        hospitalGate(test);
        passOptics(test);
        player.setPos(500.5,64,100.5);
        Orders.execute(world,player,m,"advance 1");
        var escort=m.campaign.passengerEscort(id);
        player.hurtTime=5;
        Orders.execute(world,player,m,"ride front");
        test.assertTrue(!m.s.transport.aboard(player),"Passenger escaped the middle of a hit");
        player.hurtTime=0;
        var offered=readyRide(m,player,"ride front ");
        test.assertTrue(!offered.terms().isEmpty() && Orders.execute(world,player,m,offered.booking()+"/old").startsWith("Рейс изменился")
                && !m.s.transport.aboard(player),"Stale ride terms accepted");
        var msg=Orders.execute(world,player,m,offered.booking());
        var start=Views.forPlayer(player,m).field().transport();
        test.assertTrue(start.aboard() && start.guards()==6 && TransportService.mounted(player),"Boarding failed: "+msg);
        Orders.execute(world,player,m,"ride home");
        test.assertTrue(TransportService.view(m,player).destinationZ()==start.destinationZ(),"Second seat allowed");
        int ticks=0;
        while(m.s.transport.aboard(player) && ticks<2400) {
            var rider=new Campaign.Player(id,player.getX(),player.getZ(),false);
            m.campaign.tick(java.util.List.of(rider),m.s.transport.presence(m));
            m.s.transport.update(world,m,party);
            test.assertTrue(world.noCollision(player),"Passenger hit an obstacle at "+player.position());
            if(++ticks==20)m.s.transport.project(world,m,party);
            if(ticks==330) {
                Orders.execute(world,player,m,"pause on");
                m.s.transport.suspend(player);
                long before=m.time();
                int reserve=m.campaign.reserve();
                var saved=m.bytes();
                String mismatched=new String(saved,java.nio.charset.StandardCharsets.UTF_8)
                        .replace(ru.lastbahmut.core.BuildIdentity.ID,"another-build");
                boolean rejected=false;
                try {m.restore(mismatched.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
                catch(IllegalStateException ex) {rejected=ex.getMessage().contains("сборк");}
                test.assertTrue(rejected,"Accepted a different build");
                m.restore(saved);
                for(int n=0;n<432000;n++)m.campaign.tick(java.util.List.of(),java.util.List.of());
                test.assertTrue(m.s.paused && m.campaign.reserve()==reserve && m.time()==before
                        && Views.forPlayer(player,m).field().briefing().stream().anyMatch(x->x.contains("Commander →")),
                        "Pause consumed resources or the ride went missing");
                Orders.execute(world,player,m,"pause off");
                System.out.println("LB-BREAK PASS mismatched build rejected, 432000 empty ticks paused, ride restored");
            }
            if(ticks==331)test.assertTrue(TransportService.mounted(player)
                    && TransportService.view(m,player).guards()==6,"Lost seat on campaign reload");
        }
        test.assertTrue(!player.isPassenger() && !m.s.transport.aboard(player) && player.getZ()>680
                && player.getZ()<710 && world.noCollision(player),"Unsafe stop at "+player.position()+" after "+ticks);
        test.assertTrue(m.campaign.units().stream().filter(u->escort.contains(u.id())
                && Math.hypot(u.x()-player.getX(),u.z()-player.getZ())<13).count()==6,"Lost escort in transit");
        readyRide(m,player,"ride home");
        Orders.execute(world,player,m,"ride home");
        test.assertTrue(TransportService.mounted(player),"Return journey unavailable");
        Orders.execute(world,player,m,"ride leave");
        test.assertTrue(!m.s.transport.aboard(player) && !player.isPassenger(),"Passenger could not get off");
        m.s.transport.clear();
        System.out.println("LB-ROAD PASS mounted ride + 6 guards + stop + return + dismount in "+ticks+" ticks");
        hitchhike(test);
    }

    private static void hitchhike(GameTestHelper test) {
        var world=test.getLevel();
        var a=passenger(test,"RiderA");
        var b=passenger(test,"RiderB");
        var m=winterParty(a,b);
        var l=m.campaign.logistics();
        var arrows=ru.lastbahmut.economy.Depot.Item.ARROWS;
        int before=l.available(1).getOrDefault(arrows,0);
        int order=l.order(ru.lastbahmut.economy.Logistics.Mode.ONCE,0,1,arrows,128,128,1,
                ru.lastbahmut.logistics.Transport.WAGON,0,ru.lastbahmut.economy.Logistics.Path.AUTO,null,60,"");
        test.assertTrue(order>0,"No freight order");
        var p=java.util.List.of(new Campaign.Player(Match.id(a),500,100,true),new Campaign.Player(Match.id(b),500,100,true));
        for(int i=0;i<100;i++)m.campaign.tick(p,java.util.List.of());
        var live=m.campaign.passengerVehicles().getFirst();
        a.setPos(live.x(),64,live.z());
        b.setPos(live.x(),64,live.z());
        String cmd="ride board "+live.id();
        var response=Orders.execute(world,a,m,cmd);
        test.assertTrue(Orders.execute(world,b,m,cmd).contains("занято"),"No reason given to the second passenger");
        test.assertTrue(TransportService.mounted(a) && !TransportService.mounted(b),"Double-booked wagon: "+response);
        for(int i=0;i<50;i++) {
            m.campaign.tick(p,m.s.transport.presence(m));
            m.s.transport.update(world,m,java.util.List.of(a,b));
        }
        test.assertTrue(TransportService.mounted(a) && a.getZ()>live.z()+3,"Passenger lost moving freight wagon");
        Orders.execute(world,a,m,"ride leave");
        test.assertTrue(!a.isPassenger(),"Passenger could not leave freight wagon");
        for(int i=0;i<1200;i++)m.campaign.tick(p,java.util.List.of());
        test.assertTrue(l.available(1).getOrDefault(arrows,0)==before+128,"Delivery changed while carrying passenger");
        m.s.transport.clear();
        System.out.println("LB-LIFT PASS moving wagon + exclusive seat + early exit + 128 arrows delivered");
    }

    private static void protectedSeat(GameTestHelper test) {
        var world=test.getLevel();
        var rider=passenger(test,"GuardedRider");
        var m=winterParty(rider);
        rider.setPos(500.5,64,100.5);
        var shot=net.minecraft.world.entity.EntityType.ARROW.create(world);
        shot.setOwner(rider);
        var bow=new ItemStack(Items.BOW);
        var glass=new ItemStack(Items.SPYGLASS);
        readyRide(m,rider,"ride front ");
        String action=Orders.execute(world,rider,m,"ride front");
        test.assertTrue(TransportService.mounted(rider),"No protected seat: "+action);
        for(int i=0;i<2;i++) {
            Stations.set(m,rider,"talk");
            test.assertTrue(m.s.receivers.isEmpty(),"HQ receiver seized from passenger seat");
            test.assertTrue(MatchServer.blockedShot(m,shot) && MatchServer.blockedUse(m,rider,bow)
                    && MatchServer.blockedUse(m,rider,glass)
                    && Orders.execute(world,rider,m,"spot").contains("недоступна"),"Fired or scouted from a seat");
            if(i==0) {
                m.s.transport.suspend(rider);
                m.restore(m.bytes());
                test.assertTrue(!rider.isPassenger() && m.s.transport.aboard(rider),"Lost unprojected seat");
            }
        }
        m.s.transport.disconnect(world,rider,m);
        test.assertTrue(!m.s.transport.aboard(rider) && !MatchServer.blockedShot(m,shot)
                && !MatchServer.blockedUse(m,rider,bow) && !MatchServer.blockedUse(m,rider,glass),
                "Combat unavailable after dismount");
        m.s.transport.clear();
        System.out.println("LB-SEAT PASS protected seat + reload + dismount");
    }

    private static void passengerBattery(GameTestHelper test) {
        var world=test.getLevel();
        var rider=passenger(test,"BatteryRider");
        var m=winterParty(rider,passenger(test,"Staff"));
        String id=Match.id(rider);
        int x=406,z=282;
        for(int px=x-7;px<=x+14;px++)for(int pz=z-9;pz<=z+7;pz++)for(int y=61;y<=73;y++)
            world.setBlock(new BlockPos(px,y,pz),(y<64?Blocks.DIRT:Blocks.AIR).defaultBlockState(),2);
        world.addNewPlayer(rider);
        Participants.enter(world,rider,m,m.s.team.get(id));
        rider.setPos(x+5.5,64,z+.5);
        var plan=Orders.execute(world,rider,m,"plan gun 406 282 2 1 0 2");
        Orders.execute(world,rider,m,"works crew 2");
        var here=java.util.List.of(new Campaign.Player(id,x+5,z,true));
        for(int i=0;i<5200 && !m.s.works.queue(1).isEmpty();i++) {
            m.s.works.tick(world,m);
            m.campaign.tick(here,java.util.List.of());
        }
        test.assertTrue(!m.s.works.workshop(rider,m).guns().isEmpty(),"No cannon by the road: "+plan+" "+m.s.works.queue(1));
        Orders.execute(world,rider,m,"works crew 0");
        var hired=Orders.execute(world,rider,m,"recruit 3");
        test.assertTrue(!m.campaign.squads(id).isEmpty(),"Cannot recruit gunners: "+hired);
        long squad=m.campaign.squads(id).getFirst();
        var guards=m.campaign.units().stream().filter(u->u.squad()==squad).map(Campaign.Unit::id).toList();
        for(long man:guards)m.campaign.seated(man,x+4.5,z+.5,-1);
        rider.setPos(x+9.5,64,z+.5);
        var ready=m.s.works.workshop(rider,m);
        test.assertTrue(ready.guns().getFirst().staffed() && ru.lastbahmut.siege.FireSafety.near(ready.allies(),x,z,2),
                "Missing crew or friendly fire warning");
        // This bay clears the rear overhang and puts the actual rider inside the six-block crew radius.
        rider.setPos(x-5.5,64,z+.5);
        readyRide(m,rider,"ride squad "+squad+" -1");
        var seats=Orders.execute(world,rider,m,"ride squad "+squad+" -1");
        test.assertTrue(TransportService.mounted(rider) && guards.stream().allMatch(m.s.transport::embarked)
                && rider.distanceToSqr(x+.5,64,z+.5)<=36 && !m.s.works.workshop(rider,m).guns().getFirst().staffed(),
                "Embarked crew counted at the cannon: "+seats+" "+rider.position());
        m.s.transport.disconnect(world,rider,m);
        for(long man:guards)m.campaign.seated(man,x+14.5,z+.5,-1);
        rider.setPos(x+4.5,64,z+.5);
        m.campaign.skipPreparation();
        m.campaign.tick(here,java.util.List.of());
        m.s.intel.record(id,"observed","Дозор",406,332,m.time());
        String cmd="fire 406 332 smoke 1 1";
        String order=Orders.execute(world,rider,m,cmd);
        test.assertTrue(order.startsWith("Огневая задача"),"Cannot schedule the deferred shot: "+order);
        rider.setPos(x+.5,64,z+6.5);
        readyRide(m,rider,"ride home");
        var trip=Orders.execute(world,rider,m,"ride home");
        test.assertTrue(TransportService.mounted(rider) && rider.distanceToSqr(x+.5,64,z+.5)<=36
                && Orders.execute(world,rider,m,cmd).contains("Сначала высадитесь"),"Fire from a protected seat: "+trip);
        for(int i=0;i<25;i++) {
            for(long man:guards)m.campaign.seated(man,x+14.5,z+.5,-1);
            m.campaign.tick(here,java.util.List.of());
            m.s.works.tick(world,m);
        }
        test.assertTrue(m.s.works.workshop(rider,m).guns().getFirst().ammo()==6,"Shell fired without a ground crew");
        m.s.transport.disconnect(world,rider,m);
        rider.setPos(x+4.5,64,z+.5);
        for(int i=0;i<25;i++) {
            m.campaign.tick(here,java.util.List.of());
            m.s.works.tick(world,m);
        }
        test.assertTrue(m.s.works.workshop(rider,m).guns().getFirst().ammo()==5,"Dismounted operator did not resume the shot");
        var network=m.campaign.logistics();
        var rounds=ru.lastbahmut.economy.Depot.Item.SHELLS;
        int store=network.create(x+13,z,8);
        test.assertTrue(store>0 && network.deposit(store,java.util.Map.of(rounds,3)) &&
                network.reserve(store,java.util.Map.of(rounds,2)),"Cannot stock field magazine");
        m.s.team.get(id).kit="engineer";
        var gun=m.s.works.workshop(rider,m).guns().getFirst();
        test.assertTrue(gun.refill()==1 && gun.supply()==1,"Incorrect free supply: "+gun);
        String reload="repair gun "+gun.id()+" 1";
        Orders.execute(world,rider,m,"repair gun "+gun.id()+" 2");
        Orders.execute(world,rider,m,"repair gun 9999 1");
        rider.setPos(x+12,64,z);
        Orders.execute(world,rider,m,reload);
        rider.setPos(x+5.5,64,z+.5);
        test.assertTrue(m.s.works.queue(2).isEmpty(),"Bad refill cost, target or range");
        String accepted=Orders.execute(world,rider,m,reload);
        Orders.execute(world,rider,m,reload);
        test.assertTrue(m.s.works.queue(2).size()==1,"Duplicate reload: "+accepted);
        rider.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_AXE));
        rider.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,ItemStack.EMPTY);
        for(int i=0;i<240 && !m.s.works.queue(1).isEmpty();i++) {
            m.s.works.labor(rider,m,true);
            m.s.works.tick(world,m);
            m.campaign.tick(here,java.util.List.of());
        }
        m.s.works.labor(rider,m,false);
        test.assertTrue(m.s.works.workshop(rider,m).guns().getFirst().ammo()==6 &&
                network.store(store).goods().get(rounds)==2 && network.available(store).getOrDefault(rounds,0)==0,
                "Refill payment or labor failed: "+m.s.works.queue(1));
        System.out.println("LB-REFILL PASS selected battery, local stock, reserve protected, one round paid");
        m.s.works.clear();
        m.s.transport.clear();
        Participants.leave(rider);
        world.removePlayerImmediately(rider,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        System.out.println("LB-BATTERY PASS mounted squad and operator excluded, delayed mission resumed on foot");
    }

    private static void woundedEscort(GameTestHelper test) {
        var world=test.getLevel();
        var rider=passenger(test,"SquadRider");
        var m=winterParty(rider,passenger(test,"SecondRider"));
        rider.setPos(500.5,64,100.5);
        Orders.execute(world,rider,m,"recruit 8");
        long squad=m.campaign.squads(Match.id(rider)).getFirst();
        var squadIds=m.campaign.units().stream().filter(u->u.squad()==squad).map(Campaign.Unit::id).toList();
        squadIds.stream().skip(6).forEach(m.campaign::killed);
        var offer=readyRide(m,rider,"ride squad "+squad+" ");
        test.assertTrue(offer.enabled() && offer.detail().contains("6 едут · 2 ранены"),"Escort: "+offer.detail());
        Orders.execute(world,rider,m,offer.action());
        test.assertTrue(m.s.transport.aboard(rider) && squadIds.stream().filter(m.s.transport::embarked).count()==6,
                "Incorrect group on board");
        m.s.transport.suspend(rider);
        m.restore(m.bytes());
        test.assertTrue(squadIds.stream().filter(m.s.transport::embarked).count()==6,"Lost escort on reload");
        m.s.transport.disconnect(world,rider,m);
        test.assertTrue(squadIds.stream().noneMatch(m.s.transport::embarked)
                && squadIds.stream().filter(m.campaign.rescue()::wounded).count()==2
                && m.campaign.units().stream().filter(u->u.squad()==squad).count()==6,"Duplicated or lost escort");
        m.s.transport.clear();
        System.out.println("LB-ESCORT PASS six passengers + two wounded + reload + disconnect");
    }

    private static void ambulance(GameTestHelper test) {
        var world=test.getLevel();
        var rider=passenger(test,"AmbulanceDriver");
        var patient=passenger(test,"Stretcher");
        var party=java.util.List.of(rider,patient);
        var m=winterParty(rider,patient);
        for(int x=450;x<=511;x++)for(int z=90;z<=210;z++) {
            world.setBlock(new BlockPos(x,63,z),Blocks.SNOW_BLOCK.defaultBlockState(),2);
            for(int y=64;y<=67;y++)world.setBlock(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState(),2);
        }
        buildArea(world,m,450,511,90,210);
        var id=Match.id(rider);
        String casualty=Match.id(patient);
        m.s.team.get(id).kit="medic";
        for(var p:party) {
            world.addNewPlayer(p);
            Participants.enter(world,p,m,m.s.team.get(Match.id(p)));
            p.setPos(500.5,64,p==rider?100.5:101.5);
        }
        var wounded=m.s.team.get(casualty);
        Medics.wound(world,patient,m,wounded);
        Orders.execute(world,rider,m,Medics.prompt(world,rider,m).aidCommand());
        for(int i=0;i<60;i++)Medics.tick(world,m,party);
        Orders.execute(world,rider,m,Medics.prompt(world,rider,m).carryCommand());
        readyRide(m,rider,"ride aid hospital "+casualty);
        String cmd="ride aid hospital "+casualty;
        String answer=Orders.execute(world,rider,m,cmd);
        test.assertTrue(TransportService.mounted(rider) && Medics.evacuating(m) && Medics.status(m,wounded).contains("до остановки"),
                "No ETA aboard the ambulance: "+answer);
        int stock=m.campaign.materials(),deadline=wounded.down;
        var holding=party.stream().map(p->new Campaign.Player(Match.id(p),500,100,false)).toList();
        var gate=m.map.point("hospital");
        int elapsed=0;
        while(m.s.transport.aboard(rider) && elapsed<400) {
            if(elapsed==20) {
                Orders.execute(world,rider,m,"pause on");
                m.s.transport.suspend(rider);
                Medics.clear(world,m);
                var paused=m.bytes();
                m.restore(paused);
                // No bearer at resume. Drop the stretcher on solid ground, never at seat height.
                m.s.transport.cancelOnResume(m,id);
                var injury=m.s.team.get(casualty).injury;
                test.assertTrue(!m.s.transport.aboard(rider) && injury.care.lead()==null && injury.y==64
                        && world.getBlockState(BlockPos.containing(injury.x,63,injury.z)).isSolid(),
                        "Offline bearer left the patient above the road");
                // Same checkpoint, this time the driver returned before resuming.
                m.restore(paused);
                wounded=m.s.team.get(casualty);
                Orders.execute(world,rider,m,"pause off");
                test.assertTrue(id.equals(wounded.injury.care.lead()) && m.s.transport.aboard(rider),
                        "A returning driver lost the stretcher");
            }
            if(elapsed==30) {
                // Script a pass through the admission area while the physical seat is still occupied.
                rider.setPos(gate.x()+.5,64,gate.z()+.5);
                Medics.anchorStretcher(m,rider);
            }
            Medics.tick(world,m,party);
            test.assertTrue(wounded.injury.care.bed()==null && wounded.down==deadline-elapsed-1 && stock==m.campaign.materials(),
                    "A passing seat bought a bed, or the clock stopped at "+elapsed);
            m.campaign.tick(holding,m.s.transport.presence(m));
            m.s.transport.update(world,m,party);
            elapsed++;
            if(elapsed==21)test.assertTrue(TransportService.mounted(rider),"Ambulance did not resume");
        }
        test.assertTrue(!rider.isPassenger() && Math.hypot(rider.getX()-gate.x(),rider.getZ()-gate.z())<16
                && id.equals(wounded.injury.care.lead()),"Ambulance failed to reach the ward: "+rider.position());
        rider.setPos(gate.x()+.5,64,gate.z()-5.5);
        Medics.anchorStretcher(m,rider);
        Medics.tick(world,m,party);
        test.assertTrue(wounded.injury.care.bed()!=null && !Medics.evacuating(m) && m.campaign.materials()==stock-2,
                "Admission on foot did not bill two materials");
        Medics.tick(world,m,party);
        test.assertTrue(m.campaign.materials()==stock-2,"Double charge for admission");
        Medics.clear(world,m);
        m.s.transport.clear();
        for(var p:party) {
            Participants.leave(p);
            world.removePlayerImmediately(p,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
        System.out.println("LB-AMBULANCE PASS pause, absent/returned bearer, no bill aboard, one admission after "+elapsed+" ticks");
    }

    private static void relief(GameTestHelper test) {
        var world=test.getLevel();
        var first=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"LeadMedic"));
        var second=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"OtherMedic"));
        var patient=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"Wounded"));
        var players=java.util.List.<net.minecraft.server.level.ServerPlayer>of(first,second,patient);
        var m=winterParty(first,second,patient);
        for(var player:players) {
            var member=m.s.team.get(Match.id(player));
            if(player!=patient)member.kit="medic";
            world.addNewPlayer(player);
            Participants.enter(world,player,m,member);
            player.setPos(500.5,64,player==patient?101.5:100.5);
        }
        var wounded=m.s.team.get(Match.id(patient));
        Medics.wound(world,patient,m,wounded);
        var offer=Medics.prompt(world,first,m);
        var competing=Medics.prompt(world,second,m);
        test.assertTrue(offer.aidCommand().equals("aid bandage p"+Match.id(patient))
                && offer.aidCommand().equals(competing.aidCommand()),"No shared dressing target");
        int a=first.getInventory().countItem(Items.PAPER),b=second.getInventory().countItem(Items.PAPER);
        Orders.execute(world,patient,m,"giveup");
        Orders.execute(world,first,m,offer.aidCommand());
        test.assertTrue(Medics.status(m,wounded).contains("Commander") && Medics.status(m,wounded).contains("3 с"),
                "No helper or ETA");
        Orders.execute(world,second,m,competing.aidCommand());
        for(int i=0;i<60;i++)Medics.tick(world,m,players);
        test.assertTrue(first.getInventory().countItem(Items.PAPER)==a-1 && second.getInventory().countItem(Items.PAPER)==b
                && wounded.down==ru.lastbahmut.medical.MedicalStation.EVACUATION_TICKS,"Two dressings billed");
        test.assertTrue(Orders.execute(world,patient,m,"giveup confirm").contains("заново") && wounded.down>0,
                "Pre-dressing refusal applied after stabilization");
        var npc=m.campaign.units().stream().filter(Campaign.Unit::human).findFirst().orElseThrow().id();
        m.campaign.seated(npc,500.5,103.5,-1);
        m.campaign.killed(npc);
        String soldier=Medics.prompt(world,second,m).aidCommand();
        test.assertTrue(soldier.equals("aid bandage n"+npc),"Stable player intercepted a bleeding soldier: "+soldier);
        Orders.execute(world,first,m,soldier);
        Orders.execute(world,second,m,soldier);
        test.assertTrue(m.campaign.rescue().busy(Match.id(first)) && !m.campaign.rescue().busy(Match.id(second))
                && wounded.injury.care.helper()==null,"Stale soldier ID silently changed patients");
        var carry=Medics.prompt(world,second,m).carryCommand();
        Orders.execute(world,second,m,carry);
        var ward=readyRide(m,second,"ride aid hospital "+Match.id(patient));
        test.assertTrue(ward.enabled() && ward.detail().contains("койки 6"),"Missing ambulance capacity: "+ward.detail());
        // A ward can fill after the route was shown, before the carrier confirms the ride.
        var admissions=m.campaign.units().stream().filter(Campaign.Unit::human).limit(6).map(Campaign.Unit::id).toList();
        for(long id:admissions) {
            m.campaign.killed(id);
            m.campaign.rescue().queueHamlet(id,m.time(),false);
        }
        m.campaign.tick(java.util.List.of(new Campaign.Player(Match.id(first),500,100,true)),java.util.List.of());
        var full=TransportService.view(m,second).options().stream()
                .filter(o->o.action().equals(ward.action())).findFirst().orElseThrow();
        test.assertTrue(!full.enabled() && full.detail().contains("Все койки заняты")
                && Orders.execute(world,second,m,ward.action()).contains("Все койки заняты"),
                "Stale ambulance admitted to a full ward: "+full.detail());
        var hospital=m.map.point("hospital");
        second.setPos(hospital.x()+.5,64,hospital.z()+.5);
        Medics.anchorStretcher(m,second);
        int before=wounded.down;
        Medics.tick(world,m,players);
        test.assertTrue(wounded.injury.waitingForBed && wounded.injury.care.bed()==null && wounded.down==before-1,
                "Evacuation clock paused in a queue");
        Orders.execute(world,patient,m,"leave");
        test.assertTrue(m.s.departed.get(Match.id(patient))==wounded && Match.id(second).equals(wounded.injury.care.lead()),
                "Patient exit severed the stretcher");
        Orders.execute(world,second,m,"leave ");
        test.assertTrue(wounded.injury.care.lead()==null && wounded.injury.care.partner()==null,
                "Bearer left without releasing the stretcher");
        Orders.execute(world,first,m,"leave");
        test.assertTrue(!m.campaign.rescue().busy(Match.id(first)),"Absent medic kept the soldier");
        Medics.clear(world,m);
        replacement(test,first,second);
        forwardPost(test,second);
        for(var player:players)world.removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        System.out.println("LB-RELIEF PASS contested dressing + soldier priority + ambulance + one replacement");
    }

    private static void forwardPost(GameTestHelper test,FakePlayer second) {
        var world=test.getLevel();
        // FakePlayer's packet connection ignores the teleport used for respawns.
        var first=passenger(test,"ForwardRider");
        world.addNewPlayer(first);
        var players=java.util.List.<net.minecraft.server.level.ServerPlayer>of(first,second);
        int slowest=0,lastAction=0;
        for(int index=3;index<=5;index++) {
            var m=winterParty(first,second);
            var events=new java.util.ArrayList<String>();
            m.returns=new ReturnEvents(events::add);
            var flag=m.map.flags().get(index);
            int x=flag.x(),z=flag.z();
            for(var p:players) {
                Participants.enter(world,p,m,m.s.team.get(Match.id(p)));
                p.setPos(x+.5,64,z+.5);
            }
            test.assertTrue(m.campaign.skipPreparation(),"No battlefield for the post");
            var assault=players.stream().map(p->new Campaign.Player(Match.id(p),x,z,true)).toList();
            // The test starts with a supplied, uncontested position on each flank.
            for(int i=0;i<1900;i++) {
                if(i%20==0)for(var u:m.campaign.units())
                    if(!u.human() && Math.hypot(u.x()-x,u.z()-z)<270)m.campaign.killed(u.id());
                m.campaign.tick(assault,java.util.List.of());
            }
            var site=m.campaign.reinforcementPost(x+.5,z+220.5,p->true);
            test.assertTrue(site.z()==z-32,"Forward post never deployed at "+flag);
            for(int px=x-18;px<=x+18;px++)for(int pz=z-34;pz<=z-30;pz++)
                world.setBlock(new BlockPos(px,63,pz),Blocks.SNOW_BLOCK.defaultBlockState(),2);
            buildArea(world,m,x-18,x+18,z-34,z-30);
            var baseline=m.bytes();
            for(int trial=0;trial<4;trial++) {
                if(trial!=0)m.restore(baseline);
                // The last run forces a safe alternative instead of the central landing.
                var obstacle=new BlockPos(site.x(),site.y(),site.z());
                var original=world.getBlockState(obstacle);
                if(trial==3)world.setBlock(obstacle,Blocks.STONE.defaultBlockState(),2);
                var patient=m.s.team.get(Match.id(first));
                events.clear();
                patient.falls=(index-3)*4+trial;
                int wx=x+trial*15,wz=z+220-trial*40;
                first.setPos(wx+.5,64,wz+.5);
                Medics.wound(world,first,m,patient);
                var view=Views.forPlayer(first,m);
                var post=view.returnPoint();
                test.assertTrue(post!=null && post.z()==site.z() && (trial!=3 || post.x()!=obstacle.getX())
                        && view.field().care().giveUpCost().contains("резерва")
                        && Views.forPlayer(second,m).returnPoint()==null,"Private post forecast missing or leaked: "+post);
                int ticks=0;
                var holding=java.util.List.of(new Campaign.Player(Match.id(first),wx,wz,false),assault.getLast());
                while(first.isSpectator() && ticks<90*20) {
                    Medics.tick(world,m,players);
                    m.campaign.tick(holding,java.util.List.of());
                    ticks++;
                }
                var at=first.blockPosition();
                test.assertTrue(ticks>0 && ticks<90*20 && !first.isSpectator() && patient.down==0 && patient.respawn==0
                        && at.getZ()==site.z() && Math.abs(at.getX()-x)<=16 && at.getY()==site.y()
                        && (trial!=3 || !at.equals(obstacle)),"Expected forward post near "+site+" at "+at+" after "+ticks);
                slowest=Math.max(slowest,ticks);
                test.assertTrue(events.size()==1 && events.getFirst().contains("/post answer=arrived reason=- ms="+ticks*50)
                        && Views.forPlayer(first,m).returnPoint()==null,"Spawn counted as action: "+events);
                if(trial==3)world.setBlock(obstacle,original,2);
                // A scripted casualty waits two blocks from the post. Count a completed dressing, not the click.
                second.setPos(at.getX()+.5,64,at.getZ()+2.5);
                Medics.wound(world,second,m,m.s.team.get(Match.id(second)));
                if(!first.getInventory().contains(new net.minecraft.world.item.ItemStack(Items.PAPER)))
                    first.getInventory().add(new net.minecraft.world.item.ItemStack(Items.PAPER));
                String aid=Medics.prompt(world,first,m).aidCommand();
                test.assertTrue(aid.equals("aid bandage p"+Match.id(second)),"No wounded partner at the post: "+aid);
                Orders.execute(world,first,m,aid);
                var acting=java.util.List.of(new Campaign.Player(Match.id(first),at.getX(),at.getZ(),true));
                for(int care=0;care<105;care++) {
                    if(care==50 && trial==1)m.restore(m.bytes());
                    Medics.tick(world,m,players);
                    m.campaign.tick(acting,java.util.List.of());
                    m.returns.tick(m,players);
                    if(care<99)test.assertTrue(events.size()==1,"Incomplete dressing counted: "+events);
                }
                test.assertTrue(events.size()==2 && events.getLast().endsWith("/post answer=active reason=care ms="+(ticks+100)*50),
                        "First action not observed exactly once: "+events);
                lastAction=Math.max(lastAction,ticks+100);
                events.forEach(System.out::println);
                Medics.clear(world,m);
                second.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                second.setHealth(second.getMaxHealth());
                second.setPos(x+.5,64,z+.5);
            }
            for(var p:players)Participants.leave(p);
        }
        world.removePlayerImmediately(first,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        System.out.println("LB-POST PASS 12 returns across three posts, max "+slowest+" ticks, scripted dressing by "+lastAction);
    }

    private static void replacement(GameTestHelper test,FakePlayer first,FakePlayer second) {
        var world=test.getLevel();
        var m=winterParty(first,second);
        var players=java.util.List.<net.minecraft.server.level.ServerPlayer>of(first,second);
        Orders.execute(world,first,m,"work BANDAGE 1");
        while(m.campaign.reserve()>0)test.assertTrue(m.campaign.respawn(),"No reserve spending");
        for(var p:players) {
            var member=m.s.team.get(Match.id(p));
            Participants.enter(world,p,m,member);
            Medics.wound(world,p,m,member);
            test.assertTrue(Medics.prompt(world,p,m).giveUpCost().contains("резерв пуст"),
                    "No warning about an empty reserve");
            Orders.execute(world,p,m,"giveup");
            test.assertTrue(member.down>0 && Medics.prompt(world,p,m).giveUpCommand().equals("giveup confirm"),
                    "Single click cost a life");
            Orders.execute(world,p,m,"giveup confirm");
            Orders.execute(world,p,m,"carry home");
            test.assertTrue(member.injury.returnHome && Medics.prompt(world,p,m).aidCommand().equals("aid request")
                    && Medics.status(m,member).contains("нет резерва"),"No relief instructions");
            Orders.execute(world,p,m,"aid request");
            test.assertTrue(Medics.prompt(world,p,m).aidCommand().isEmpty(),"No call cooldown");
        }
        for(int i=0;i<320;i++)Medics.tick(world,m,players);
        test.assertTrue(players.stream().allMatch(p->p.isSpectator()),"Free replacement");
        var opts=Views.forPlayer(first,m).field().relief();
        String action=opts.stream().filter(r->r.source().equals("бинты")).findFirst().orElseThrow().command();
        test.assertTrue(Views.forPlayer(second,m).field().relief().isEmpty(),"Ordinary soldier can release a shift");
        Orders.execute(world,second,m,action);
        Orders.execute(world,first,m,"relief BANDAGE 2");
        test.assertTrue(m.campaign.reserve()==0,"No authority or wrong shift size accepted");
        String released=Orders.execute(world,first,m,action);
        Orders.execute(world,first,m,action);
        test.assertTrue(Views.forPlayer(first,m).field().relief().isEmpty(),"Shift offered twice");
        test.assertTrue(m.campaign.reserve()==1,"Cannot release a worker: "+released);
        for(int i=0;i<50;i++)Medics.tick(world,m,players);
        test.assertTrue(m.campaign.reserve()==0 && players.stream().filter(p->!p.isSpectator()).count()==1
                && m.s.team.values().stream().filter(me->me.respawn>0).count()==1,"One worker returned two players");
        Medics.clear(world,m);
        for(var p:players)Participants.leave(p);
    }

    private static void winterOpening(GameTestHelper test,FakePlayer player) {
        var m=winterParty(player);
        var id=Match.id(player);
        var stops=ru.lastbahmut.maps.Workstations.all(m.map);
        var hall=stops.stream().filter(s->s.id().equals("village")).findFirst().orElseThrow();
        var barracks=stops.stream().filter(s->s.id().equals("barracks")).findFirst().orElseThrow();
        var pre=Facilities.ledger(m,player,hall,"test");
        test.assertTrue(!pre.online() && pre.objective().x()==508 && pre.objective().z()==750,
                "Village should point to the actual neutral flag");
        var ranks=Facilities.ledger(m,player,barracks,"test").entries();
        test.assertTrue(ranks.stream().anyMatch(r->r.id().equals("dismiss"+m.campaign.solo().escort())),
                "Missing escort return action");
        test.assertTrue(Views.forPlayer(player,m).field().canOpenFront(),"Solo opening missing from board");
        var level=test.getLevel();
        var original=player.position();
        player.setPos(450.5,64,419.5);
        var reserve=m.campaign.reserve();
        Orders.execute(level,player,m,"hamlet 0 mark-FIRST");
        Orders.execute(level,player,m,"hamlet 1 mark-GRAIN");
        Orders.execute(level,player,m,"hamlet 2 help");
        var cart=Views.forPlayer(player,m).field().hamlet();
        test.assertTrue(cart.marked()==9 && cart.aboard()==0 && m.campaign.reserve()==reserve-1,
                "Sergeant should charge one driver for the selected cargo: "+cart);
        for(int i=0;i<81;i++) {
            m.campaign.tick(java.util.List.of(new Campaign.Player(id,450,419,true)),java.util.List.of());
            m.s.hamlet.tick(level,m);
        }
        m.restore(m.bytes());
        cart=Views.forPlayer(player,m).field().hamlet();
        test.assertTrue(cart.marked()==8 && cart.aboard()==1 && m.campaign.reserve()==reserve-1,
                "Lost the second selected load on restart: "+cart);
        test.assertTrue(m.campaign.spendMaterial(m.campaign.materials()-2),"Failed to keep one hospital admission");
        Orders.execute(test.getLevel(),player,m,"advance 1");
        Orders.execute(test.getLevel(),player,m,"advance 0");
        var goal=m.campaign.solo().order();
        test.assertTrue(goal!=null && goal.x()==508 && goal.z()==750,"Lost selected lane");
        var present=java.util.List.of(new Campaign.Player(id,508,750,true));
        player.setPos(508.5,64,750.5);
        for(int i=0;i<1960;i++) {
            m.campaign.tick(present,java.util.List.of());
            m.s.hamlet.tick(level,m);
            if(i==699) {
                var progress=m.campaign.captureNear(508,750);
                Orders.execute(test.getLevel(),player,m,"pause on");
                m.restore(m.bytes());
                test.assertTrue(m.s.paused && m.campaign.paused(),"Restored unpaused");
                Orders.execute(test.getLevel(),player,m,"pause off");
                test.assertTrue(progress!=null && progress.progress()>0 &&
                        progress.equals(m.campaign.captureNear(508,750)),"Lost partial village capture");
            }
            // This scenario verifies production after a successful defence, not passive capture.
            if(i%20==0)for(var u:m.campaign.units())
                if(!u.human() && Math.hypot(u.x()-508,u.z()-750)<24)m.campaign.killed(u.id());
        }
        var post=Facilities.ledger(m,player,hall,"test");
        test.assertTrue(post.online() && post.objective()!=null && post.objective().x()==637 && post.objective().z()==648,
                "After capture village should lead to the sawmill: "+post);
        var shift=Views.forPlayer(player,m).field().firstShift();
        test.assertTrue(shift!=null && shift.blocked().isEmpty() && shift.lane()==1,"Missing sawmill order");
        int people=m.campaign.reserve();
        Orders.execute(test.getLevel(),player,m,"firstshift 1");
        Orders.execute(test.getLevel(),player,m,"firstshift 1");
        test.assertTrue(m.campaign.reserve()==people-4,"Shift charged twice");
        for(int i=0;i<200;i++) {
            m.campaign.tick(present,java.util.List.of());
            m.s.hamlet.tick(level,m);
        }
        test.assertTrue(m.campaign.logistics().shifts(m.campaign::ready).stream().anyMatch(row->
                row.recipe()==ru.lastbahmut.economy.Depot.Recipe.LUMBER && row.workers()==4 && row.progress()>0),
                "Sawmill did not start production");
        System.out.println("LB-SOLO PASS barracks + early offensive + village + sawmill production");
        firstDelivery(test,player,m,present);
        player.setPos(original);
        m.s.hamlet.clear();
        m.s.works.clear();
    }

    private static void firstDelivery(GameTestHelper test,FakePlayer player,Match m,java.util.List<Campaign.Player> party) {
        var world=test.getLevel();
        var lumber=ru.lastbahmut.economy.Depot.Recipe.LUMBER;
        var workshop=ru.lastbahmut.economy.Depot.Recipe.WORKSHOP;
        var before=m.campaign.logistics().available(0).getOrDefault(lumber.product,0);
        long trip=0;
        boolean loaded=false;
        for(int i=0;i<10000;i++) {
            // Model a defended line, including the physical road between village and rear.
            if(i%20==0)for(var u:m.campaign.units())if(!u.human() && u.z()<820)m.campaign.killed(u.id());
            m.campaign.tick(party,java.util.List.of());
            m.s.hamlet.tick(world,m);
            if(i%40!=0)continue;
            var row=Views.forPlayer(player,m).field().deliveries().getFirst();
            test.assertTrue(row.type()==lumber && row.site().equals("sawmill"),"Wrong workshop in the field guide");
            if(row.phase()==ru.lastbahmut.economy.FirstDelivery.Phase.PICKUP)trip=row.trip();
            if(!loaded && row.phase()==ru.lastbahmut.economy.FirstDelivery.Phase.HAUL) {
                test.assertTrue(trip>0 && row.trip()==trip,"Shipment changed carts");
                Orders.execute(world,player,m,"pause on");
                m.restore(m.bytes());
                var paused=Views.forPlayer(player,m).field();
                test.assertTrue(paused.deliveries().getFirst().equals(row)
                        && paused.briefing().stream().filter(s->s.contains("Обоз №"+row.trip()+" · ")).count()==1,
                        "Loaded shipment missing at the break");
                Orders.execute(world,player,m,"pause off");
                loaded=true;
            }
            if(row.phase()==ru.lastbahmut.economy.FirstDelivery.Phase.RECEIVED)break;
        }
        var state=Views.forPlayer(player,m).field();
        var receipt=state.deliveries().getFirst();
        test.assertTrue(loaded && receipt.trip()==trip && receipt.destination()==0 && receipt.freeAfter()==before+80
                && m.campaign.logistics().available(0).getOrDefault(lumber.product,0)==before+80,
                "No receipt for the first 80 timber: "+receipt);
        test.assertTrue(state.hamlet().delivered()==9 && state.hamlet().waiting()==6 &&
                state.hamlet().specialist().contains("10 с вместо 15 с"),"Lost smith or grain: "+state.hamlet());
        test.assertTrue(m.campaign.materials()==0,"Hospital did not pay for treatment");
        String started=Orders.execute(world,player,m,"store batch WORKSHOP 0");
        Orders.execute(world,player,m,"store batch WORKSHOP 0");
        for(int i=0;i<2500 && m.campaign.materials()==0;i++)m.campaign.tick(party,java.util.List.of());
        test.assertTrue(m.campaign.materials()==40 && m.campaign.logistics().progress(workshop).rear()==1,
                "Failed to make construction materials: "+started);
        for(int x=400;x<=412;x++)for(int z=279;z<=291;z++)for(int y=61;y<=69;y++)
            world.setBlock(new BlockPos(x,y,z),(y<64?Blocks.DIRT:Blocks.AIR).defaultBlockState(),2);
        String plan=Orders.execute(world,player,m,"plan ditch 406 282 2 4 0 1");
        Orders.execute(world,player,m,"works crew 2");
        test.assertTrue(m.campaign.materials()==36 && m.s.works.queue(8).size()==1,"Unpaid ditch: "+plan);
        for(int i=0;i<4600 && !m.s.works.queue(8).isEmpty();i++) {
            m.s.works.tick(world,m);
            m.campaign.tick(party,java.util.List.of());
        }
        var finalView=Views.forPlayer(player,m).field();
        test.assertTrue(finalView.deliveries().getFirst().equals(receipt) && finalView.workshop().plots().stream()
                .anyMatch(p->p.ready() && p.plan().kind()==Blueprint.Kind.DITCH && p.plan().covers(406,282)),
                "Failed to build a trench from village timber: "+m.s.works.queue(8));
        System.out.println("LB-EPISODE PASS smith + grain + village + loaded cart #"+trip+
                " + restore + 80 timber + 40 materials + trench, remaining="+m.campaign.materials());
    }

    private static void trophyBattery(GameTestHelper test,Match m,FakePlayer engineer) {
        var world=test.getLevel();
        var id=Match.id(engineer);
        var c=Campaign.start("blitz",1,2,4107);
        m.campaign=c;
        m.s.works=new FieldWorks();
        m.s.team.get(id).kit="engineer";
        var gun=c.enemyBattery();
        for(int x=gun.x()-4;x<=gun.x()+4;x++)for(int z=gun.z()-4;z<=gun.z()+4;z++)
            for(int y=64;y<=69;y++)world.setBlock(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState(),2);
        m.s.works.tick(world,m);
        test.assertTrue(m.s.works.siege.hostileGun(),"Enemy gun not deployed");
        engineer.setPos(gun.x()+5,64,gun.z());
        Orders.execute(world,engineer,m,"claim");
        test.assertTrue(!m.s.works.siege.captured(),"Battery claimed before capture");
        c.skipPreparation();
        int slot=Grid.slot(gun.x(),gun.z(),m.map);
        var flag=c.objectives().get(slot);
        var men=new java.util.ArrayList<Campaign.Player>();
        for(int i=slot;i>=3;i-=3) {
            var next=c.objectives().get(i);
            men.add(new Campaign.Player(i==slot?id:"support"+i,next.x(),next.z(),true));
        }
        // This fixture starts after the defenders have been cleared. Keep the two flags uncontested.
        for(int i=0;i<1600 && !c.batteryAccess(false);i++) {
            if(i%10==0)for(var unit:c.units())if(!unit.human() && men.stream().anyMatch(
                    p->Math.hypot(unit.x()-p.x(),unit.z()-p.z())<32))c.killed(unit.id());
            c.tick(men,java.util.List.of());
        }
        test.assertTrue(c.batteryAccess(false) && !c.batteryAccess(true),"Uninspected sector "+slot+" "+c.objectives().get(slot));
        engineer.setPos(flag.x(),64,flag.z());
        var reply=Orders.execute(world,engineer,m,"inspect");
        for(int i=0;i<300;i++)c.tick(men,java.util.List.of());
        test.assertTrue(c.batteryAccess(true),"Inspection failed: "+reply);
        engineer.setPos(gun.x()+5,64,gun.z());
        reply=Orders.execute(world,engineer,m,"claim");
        test.assertTrue(m.s.works.siege.captured(),"Unable to claim gun: "+reply);
        m.restore(m.bytes());
        test.assertTrue(m.s.works.siege.captured() && !m.s.works.siege.hostileGun(),"Two owners after restore");
        Orders.execute(world,engineer,m,"claim");
        test.assertTrue(m.s.works.workshop(engineer,m).guns().size()==1,"Duplicate trophy gun");
        System.out.println("LB-TROPHY PASS flag + inspection + claim + reload + duplicate");
    }

    private static void mail(GameTestHelper test, Match m, FakePlayer scout, FakePlayer medic) {
        var world=test.getLevel();
        var id=Match.id(scout);
        var mark=m.s.intel.record(id,"test-patrol","Пехота",221,314,m.time());
        Predicate<Board.Mark> symbol=p -> p.kind().equals("intel") && p.x()==221 && p.z()==314;
        test.assertTrue(Views.forPlayer(scout,m).marks().stream().anyMatch(symbol)
                && Views.forPlayer(medic,m).marks().stream().noneMatch(symbol),"Private observation leaked");
        Orders.execute(world,scout,m,"dispatch "+mark.id()+" Мост");
        test.assertTrue(m.s.intel.available(id,m.time())==3,"Letter did not leave");
        var online=java.util.List.of(new Campaign.Player(id,scout.getX(),scout.getZ(),true));
        for(int i=0;i<5;i++)m.campaign.tick(online,java.util.List.of());
        Recon.tick(world,m,java.util.List.of(medic,scout));
        test.assertTrue(m.s.intel.received(m.time())==1 && Views.forPlayer(medic,m).marks().stream().noneMatch(symbol),
                "Letter was lost or published automatically");
        test.assertTrue(Views.forPlayer(medic,m).field().mail().entries().stream().noneMatch(r->r.id()==mark.id()),
                "Mail exposed outside front dimension");
        test.assertTrue(Recon.mail(world,medic,m).entries().stream().anyMatch(r->r.id()==mark.id() && r.action()==2
                && r.comment().equals("Мост")),"Reader cannot publish the delivered letter");
        Orders.execute(world,medic,m,"publish");
        test.assertTrue(Views.forPlayer(medic,m).marks().stream().filter(symbol).count()==1
                && m.campaign.reports().size()==1,"Published mark missing, duplicated or absent from HQ forecast");
        var next=m.s.intel.record(id,"test-second","Батарея",240,335,m.time());
        var quick=Recon.mail(world,scout,m);
        test.assertTrue(quick.latest()==next.id() && quick.destination()>0,"Quick report is missing");
        String action="reportmark "+quick.latest()+" "+quick.destination();
        int birds=m.s.intel.available(id,m.time());
        Orders.execute(world,scout,m,action);
        Orders.execute(world,scout,m,action);
        test.assertTrue(m.s.intel.available(id,m.time())==birds-1,"Repeat spent a second pigeon");
        test.assertTrue(m.s.intel.visible(Match.id(medic),m.time()).stream().noneMatch(r->r.id()==next.id()),
                "Quick report disclosed unpublished coordinates");
        var hand=new Match();
        hand.restore(m.bytes());
        var origin=scout.position();
        var post=hand.s.intel;
        var loft=post.office().get(1);
        var desk=ru.lastbahmut.intelligence.Dispatch.table(loft);
        post.office().damage(loft.stand().x(),loft.stand().z());
        var paper=post.record(id,"runner","Дозор",205,310,hand.time());
        String cmd="dispatch hand 1 "+paper.id();
        int remaining=post.available(id,hand.time());
        scout.setPos(desk.x()+8,loft.stand().y(),desk.z());
        Orders.execute(world,scout,hand,cmd);
        test.assertTrue(post.received(hand.time())==0,"Distant runner delivered a letter");
        scout.setPos(desk.x()+1,loft.stand().y(),desk.z());
        test.assertTrue(Recon.mail(world,scout,hand).handDesk()==1 && !post.office().get(1).active(),
                "Cannot find mail table at a ruined loft");
        var handed=Orders.execute(world,scout,hand,cmd);
        Orders.execute(world,scout,hand,cmd);
        test.assertTrue(post.received(hand.time())==1 && post.available(id,hand.time())==remaining
                && post.visible(Match.id(medic),hand.time()).stream().noneMatch(r->r.id()==paper.id()),
                "Hand delivery failed, published early, repeated or spent a bird: "+handed);
        java.util.function.Predicate<ru.lastbahmut.api.Board.Mark> report=
                dot->dot.kind().equals("intel") && dot.x()==205 && dot.z()==310;
        test.assertTrue(Views.forPlayer(scout,hand).marks().stream().filter(report).anyMatch(dot->!dot.published())
                && Views.forPlayer(medic,hand).marks().stream().noneMatch(report),"Unpublished report on team map");
        String published=Orders.execute(world,scout,hand,"publish "+paper.id());
        test.assertTrue(post.visible(Match.id(medic),hand.time()).stream().filter(r->r.id()==paper.id()).count()==1,
                "No publication on local map: "+published);
        test.assertTrue(Views.forPlayer(medic,hand).marks().stream().filter(report).anyMatch(dot->dot.published()),
                "No shared report on the medic's minimap");
        scout.setPos(origin);
        System.out.println("LB-MAIL PASS private + flight + inbox + publish + forecast + quick report + hand delivery at broken loft");
    }

    private static void lobbyDisconnect(GameTestHelper test) {
        var world=test.getLevel();
        var m=new Match();
        m.s.profile="blitz";
        m.map=BattleMap.load(m.s.profile);
        m.s.mapVersion=m.map.version();
        m.s.phase=Match.Phase.LOBBY;
        var chief=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"LobbyChief"));
        var deputy=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"LobbyDeputy"));
        var scout=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"LobbyScout"));
        var players=java.util.List.of(chief,scout,deputy);
        var home=m.map.spawn(true);
        var leader=Match.id(chief);
        var other=Match.id(deputy);
        m.s.leader=leader;
        for(var player:players) {
            player.setPos(home.x()+.5,home.y(),home.z()+.5);
            world.addNewPlayer(player);
            player.getInventory().add(new ItemStack(Items.EMERALD,7));
            player.inventoryMenu.setCarried(new ItemStack(Items.DIAMOND,2));
            Orders.execute(world,player,m,"join");
        }
        Orders.execute(world,chief,m,"deputy LobbyDeputy");
        Orders.execute(world,chief,m,"ready yes");
        Orders.execute(world,deputy,m,"ready yes");
        Orders.execute(world,chief,m,"start");
        test.assertTrue(!m.active(),"Unready player must prevent departure while connected");
        chief.inventoryMenu.setCarried(new ItemStack(Items.PAPER,3));
        test.assertTrue(MatchServer.logoutLobby(m,chief) && m.s.leader.equals(other) && m.s.deputy.isEmpty()
                && !m.s.team.containsKey(leader) && Participants.enrolled(chief)
                && chief.inventoryMenu.getCarried().isEmpty(),"Ready host kept a seat, lost HOME or left no successor");
        test.assertTrue(MatchServer.logoutLobby(m,scout) && !MatchServer.logoutLobby(m,scout)
                && m.s.revision==2 && m.s.team.size()==1 && m.s.departed.isEmpty(),
                "Disconnected scout blocked departure or earned free reinforcement");
        m.restore(m.bytes());
        test.assertTrue(MatchServer.returnOrResume(world,m,scout)==null && !Participants.enrolled(scout)
                && scout.getInventory().countItem(Items.EMERALD)==7,"Lobby reconnect failed to restore HOME");
        Orders.execute(world,scout,m,"join");
        test.assertTrue(!m.s.team.get(Match.id(scout)).ready,"Rejoin silently signed the player in");
        Orders.execute(world,scout,m,"leave");
        Orders.execute(world,deputy,m,"start");
        test.assertTrue(m.active() && m.s.leader.equals(other) && m.s.team.size()==1
                && m.campaign.solo()!=null && m.s.departed.isEmpty(),"Offline seat survived the checkpoint");
        test.assertTrue(MatchServer.returnOrResume(world,m,chief)==null && !Participants.enrolled(chief)
                && chief.getInventory().countItem(Items.EMERALD)==7 && chief.inventoryMenu.getCarried().is(Items.DIAMOND)
                && chief.inventoryMenu.getCarried().getCount()==2,"Late login lost HOME or retained lobby equipment");
        int reserve=m.campaign.reserve();
        Orders.execute(world,deputy,m,"pause on");
        Orders.execute(world,chief,m,"join");
        test.assertTrue(m.s.paused && !MatchServer.logoutLobby(m,deputy) && m.s.team.containsKey(other)
                && !m.s.team.containsKey(leader) && m.campaign.reserve()==reserve,"Lobby rules affected a paused game");
        Orders.execute(world,deputy,m,"pause off");
        Orders.execute(world,chief,m,"join");
        Orders.execute(world,chief,m,"join");
        test.assertTrue(m.s.team.containsKey(leader) && m.campaign.reserve()==reserve-1
                && m.s.leader.equals(other) && !MatchServer.logoutLobby(m,chief),
                "Former lobby host returned for free, paid twice or reclaimed command");
        for(var player:players) {
            Orders.execute(world,player,m,"leave");
            world.removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
        System.out.println("LB-LOBBY PASS unready logout + ready host + succession + HOME + late reinforcement");
    }

    private static void care(GameTestHelper test, Match m) {
        var world = test.getLevel();
        var medic = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"Medic"));
        var ally = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"Ally"));
        var players = java.util.List.<net.minecraft.server.level.ServerPlayer>of(ally,medic);
        m.s.leader = Match.id(medic);
        m.s.phase = Match.Phase.LOBBY;
        for (var player:players) {
            var home=m.map.spawn(true);
            player.setPos(home.x()+.5,home.y(),home.z()+.5);
            world.addNewPlayer(player);
            player.getInventory().add(new ItemStack(Items.EMERALD,7));
            Orders.execute(world,player,m,"join");
            test.assertTrue(Participants.enrolled(player),"Failed to enter match");
        }
        String suggested=Views.forPlayer(medic,m).field().recommendation();
        test.assertTrue(suggested.equals("medic"),"Missing second player's kit recommendation");
        Orders.execute(world,medic,m,"kit "+suggested);
        var lobby=Views.forPlayer(ally,m);
        test.assertTrue(lobby.rows().stream().anyMatch(row->row.endsWith("Медик"))
                && !m.s.team.get(Match.id(medic)).ready,"Role missing or automatically readied");
        if(m.s.profile.equals("blitz"))Orders.execute(world,ally,m,"kit scout");
        Orders.execute(world,medic,m,"ready");
        Orders.execute(world,medic,m,"start");
        test.assertTrue(!m.active(),"Started with unready teammate");
        Orders.execute(world,ally,m,"ready");
        Orders.execute(world,medic,m,"start");
        test.assertTrue(m.active(),"Failed to start co-op");
        var patient=m.s.team.get(Match.id(ally));
        Orders.execute(world,medic,m,"deputy Ally");
        test.assertTrue(m.s.deputy.equals(Match.id(ally)),"Deputy assignment failed");
        MatchServer.succession(m,java.util.List.of(ally));
        test.assertTrue(m.s.leader.equals(Match.id(ally)),"Command was lost on disconnect");
        var home=m.map.spawn(true);
        medic.setPos(home.x()+.5,home.y(),home.z()+.5);
        ally.setPos(home.x()+.5,home.y(),home.z()+.5);
        if(m.campaign!=null)mail(test,m,ally,medic);
        Medics.wound(world,ally,m,patient);
        MatchServer.succession(m,players);
        test.assertTrue(m.s.leader.equals(Match.id(medic)),"No fallback to HQ on injury");
        test.assertTrue(ally.isSpectator() && patient.down>0,"Wounded player still in combat");
        var paper=medic.getInventory().countItem(Items.PAPER);
        var medicine=medic.getInventory().countItem(Items.HONEY_BOTTLE);
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<60;i++) Medics.tick(world,m,players);
        test.assertTrue(medic.getInventory().countItem(Items.PAPER)==paper-1,"Bandage not consumed once");
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<160;i++) Medics.tick(world,m,players);
        test.assertTrue(!ally.isSpectator() && patient.down==0 && patient.fieldRevived
                && ally.getHealth()==8 && medic.getInventory().countItem(Items.HONEY_BOTTLE)==medicine-1,
                "Field revival failed");
        var ward=m.map.point("hospital");
        medic.setPos(ward.x()+.5,64,ward.z()-9);
        ally.setPos(ward.x()+.5,64,ward.z()-9);
        Medics.wound(world,ally,m,patient);
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<60;i++) Medics.tick(world,m,players);
        Orders.execute(world,medic,m,"aid");
        test.assertTrue(patient.injury.care.helper()==null,"Repeated field revival accepted");
        Orders.execute(world,medic,m,"carry");
        test.assertTrue(patient.injury.care.lead()!=null,"Stretcher unavailable");
        for (int z=-8;z<=-5 && patient.injury.care.bed()==null;z++) {
            medic.setPos(ward.x()+.5,ward.y(),ward.z()+z+.5);
            Medics.tick(world,m,players);
        }
        if (m.mill!=null) {
            test.assertTrue(patient.injury.waitingForBed && patient.injury.care.bed()==null,
                    "Mill patients lost their reserved beds");
            Orders.execute(world,ally,m,"giveup");
            test.assertTrue(patient.down>0,"A single click abandoned the casualty");
            Orders.execute(world,ally,m,"giveup confirm");
            test.assertTrue(patient.down==0,"Confirmation failed");
        } else {
            test.assertTrue(patient.injury.care.bed()!=null,"Campaign hospital admission failed");
            for(int i=0;i<490;i++)Medics.tick(world,m,players);
            int remaining=patient.down;
            var bed=patient.injury.care.bed();
            Orders.execute(world,ally,m,"pause on");
            test.assertTrue(!m.s.paused,"Unauthorized break");
            Orders.execute(world,medic,m,"pause on");
            m.restore(m.bytes());
            patient=m.s.team.get(Match.id(ally));
            test.assertTrue(bed!=null && bed.equals(patient.injury.care.bed()) && patient.down==remaining,
                    "Lost paid hospital bed during break");
            Orders.execute(world,medic,m,"pause off");
            for(int i=490;i<1200;i++) Medics.tick(world,m,players);
            test.assertTrue(ally.getHealth()==20 && !patient.fieldRevived && patient.down==0,"Hospital discharge failed");
        }
        if(m.campaign!=null) {
            buildAndFire(test,m,medic,ally);
            campaignServices(test,m,medic,ally);
            trophyBattery(test,m,medic);
            winterOpening(test,medic);
            winterTrip(test);
            protectedSeat(test);
            woundedEscort(test);
            relief(test);
            ambulance(test);
            passengerBattery(test);
        }
        for (var player:players) {
            Orders.execute(world,player,m,"leave");
            test.assertTrue(!Participants.enrolled(player) && player.getInventory().countItem(Items.EMERALD)==7,
                    "Original inventory not restored");
            world.removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
        System.out.println("LB-COOP PASS "+m.s.profile+" readiness + bandage + revival + carry + hospital + inventory");
    }

    @GameTest(template = "stand", timeoutTicks = 24000)
    public static void evacuation(GameTestHelper test) {
        var world = test.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) {
            test.fail("Only run this test in runGameTestServer");
            return;
        }
        try (var reader = new InputStreamReader(WorldTests.class.getResourceAsStream(
                "/data/lastbahmut/dimension/front.json"), StandardCharsets.UTF_8)) {
            var ops = world.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var stem = LevelStem.CODEC.parse(ops,JsonParser.parseReader(reader)).getOrThrow();
            test.assertTrue(stem.type().value().minY()==-64,"Unexpected terrain height");
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
        siegeSave(test);
        var map = BattleMap.load("mill");
        var builder = new MapBuilder(map,0);
        var bridge = map.point("bridge");
        var at = new BlockPos(bridge.x(),bridge.y()-1,bridge.z());
        var training = new Match();
        test.onEachTick(()->{
            if (training.active()) {
                MatchServer.advance(world,training,java.util.List.of());
                if (training.active()) return;
                var result = training.mill.view();
                test.assertTrue(training.s.phase == Match.Phase.FINISHED && result.tick()==2480
                        && result.saved()==6 && result.boxesDelivered()==20 && result.gunDelivered(),
                        "Unexpected training result: "+training.mill.report());
                System.out.println("LB-MILL RESULT "+result.tick()+" "+training.mill.report());
                test.succeed();
                return;
            }
            if (test.getTick()%2000==0) System.out.println("LB-MAP "+builder.cursor()+"/"+builder.total());
            if (!builder.tick(world,4096)) return;
            test.assertTrue(world.getBlockState(at).isSolid(),"Missing bridge deck");
            MapBuilder.setBridge(world,map,false);
            test.assertTrue(!world.getBlockState(at).isSolid(),"Broken bridge still has a road");
            MapBuilder.setBridge(world,map,true);
            test.assertTrue(world.getBlockState(at).isSolid(),"Cannot restore bridge");
            var m = new Match();
            m.map = map;
            m.s.mapVersion = map.version();
            m.s.profile = "mill";
            m.s.variant = "close-entry";
            m.start();
            m.mill.advance(800);
            var restored = new Match();
            restored.restore(m.bytes());
            restored.mill.advance(3000);
            MillSession.View result = restored.mill.view();
            test.assertTrue(result.saved()==6 && result.boxesDelivered()==17 && result.lastArrivalTick()==3560,
                    "Incorrect result after restoring an evacuation");
            training.map = map;
            training.s.mapVersion = map.version();
            training.s.profile = "mill";
            care(test,training);
            lobbyDisconnect(test);
            var field = new Match();
            field.map=BattleMap.load("blitz");
            field.s.profile="blitz";
            field.s.mapVersion=field.map.version();
            care(test,field);
        });
    }
}
