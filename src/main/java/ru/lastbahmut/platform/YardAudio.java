package ru.lastbahmut.platform;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.settlement.Settlement;

/** Sounds follow the station clock and actual work. Paused and unloaded yards stay quiet. */
final class YardAudio {
    private YardAudio() {}

    static void station(ServerLevel level, boolean travelling) {
        if (travelling) return;
        long tick = level.getGameTime();
        if (tick % 96 == 0) {
            level.playSound(null,16.9,64.75,6.1,SoundEvents.FIRE_EXTINGUISH,SoundSource.BLOCKS,.36f,.59f);
        } else if (tick % 96 == 11) {
            level.playSound(null,22.1,64.75,6.1,SoundEvents.FIRE_EXTINGUISH,SoundSource.BLOCKS,.24f,.72f);
        }
        if (tick % 330 == 0)
            level.playSound(null,19.5,73.6,5.5,SoundEvents.CHAIN_HIT,SoundSource.BLOCKS,.62f,.62f);
        if (tick % 120 == 40)
            level.playSound(null,9.5,65,-1.5,SoundEvents.CAMPFIRE_CRACKLE,SoundSource.BLOCKS,.34f,.85f);
    }

    static void work(ServerLevel level, Campaign campaign) {
        var settlement = campaign.settlement();
        var alarm = settlement.lastSignal();
        if (alarm!=null && alarm.tick()==campaign.ticks())
            level.playSound(null,alarm.x()+.5,alarm.y()+2,alarm.z()+.5,SoundEvents.BELL_BLOCK,
                    SoundSource.BLOCKS,1.6f,alarm.alarm() ? .75f : 1.15f);
        if (campaign.ticks()%5!=0) return;
        var staff = settlement.staff();
        for (var task : settlement.unloading()) {
            if (task.worker()==0 || task.work()%20>=5) continue;
            for (var worker : staff) {
                if (worker.id()!=task.worker() || !worker.active()) continue;
                level.playSound(null,worker.x(),worker.y()+.8,worker.z(),SoundEvents.BARREL_CLOSE,
                        SoundSource.BLOCKS,.62f,.8f);
                break;
            }
        }
        for (var worker : staff) {
            if (!worker.active() || worker.activity()!=Settlement.Activity.WORK || !worker.duty().equals("builder")
                    || (campaign.ticks()+worker.id()*5)%35!=0) continue;
            level.playSound(null,worker.x(),worker.y()+1,worker.z(),SoundEvents.WOOD_HIT,
                    SoundSource.BLOCKS,.4f,.92f);
        }
    }
}
