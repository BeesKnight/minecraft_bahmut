package ru.lastbahmut.evacuation;

import java.util.function.Consumer;

/** One physical wagon and four unique loads on the winter hamlet access roads. */
public final class Hamlet {
    public enum Cargo {
        FIRST("Кузнец Илья"), SECOND("Раненый · Борис"), TOOLS("Инструменты"), GRAIN("Зерно · 80");
        public final String label;
        Cargo(String label) {this.label=label;}
        public int bit() {return 1<<ordinal();}
        public String mark() {return "mark-"+name();}
        public boolean in(int mask) {return (mask&bit())!=0;}
    }
    public enum Phase { FARM, LOADING, OUT, HOME, BACK, DONE, LOST }
    public interface Services {
        boolean crew(boolean hire);
        boolean deliver(Cargo cargo);
        boolean clear(double x,double z,double endX,double endZ);
        boolean exposed(double x,double z);
    }
    public record View(int version,Phase phase,int aboard,int waiting,int delivered,int lost,
                       int x,int z,boolean near,String status,boolean toolsUsed,String specialist,int marked) {
        public int chosen(){return aboard|marked;}
        public int loadingSeconds(){return chosen()==0?0:Math.max(1,Integer.bitCount(marked))*LOAD_TICKS/20;}
    }

    // The branch along Z=419 reaches the central road. Z=207 runs past the hospital and store.
    private static final double[] X={450.5,500.5,500.5,462.5,552.5};
    private static final double[] Z={419.5,419.5,207.5,207.5,207.5};
    private static final int ALL=15,PEOPLE=3,CAPACITY=4,LOAD_TICKS=80;
    private Phase phase=Phase.FARM;
    // A mark reserves two seats. The item stays at the ruins until the loader finishes.
    private int aboard,marked,delivered,lost,version,waypoint,work,danger,farmDanger;
    private double x=X[0],z=Z[0];
    private float yaw=-90;
    private boolean toolsUsed;
    private String delay="";

    public double x(){return x;}
    public double z(){return z;}
    public float yaw(){return yaw;}
    public boolean finished(){return phase==Phase.LOST || phase==Phase.DONE;}
    public boolean staffed(){return phase==Phase.LOADING || phase==Phase.OUT || phase==Phase.BACK;}
    public int waiting(){return ALL & ~(aboard|delivered|lost);}
    public int delivered(){return delivered;}
    public int passengers(){return Integer.bitCount(aboard&PEOPLE);}
    public int boxes(){return Integer.bitCount(aboard&~PEOPLE);}
    private boolean full(){return Integer.bitCount(aboard|marked)*2>=CAPACITY;}

    public boolean takeTools() {
        if(toolsUsed || !Cargo.TOOLS.in(delivered))return false;
        return toolsUsed=true;
    }
    public View view(boolean near) { return view(near,""); }
    public View view(boolean near,String specialist) {
        return new View(version,phase,aboard,waiting(),delivered,lost,(int)x,(int)z,near,status(),toolsUsed,
                Cargo.FIRST.in(delivered)?specialist:"",marked);
    }
    private String status() {
        if(danger>0)return "Перехват через "+Math.ceilDiv(200-danger,20)+" с · прикройте повозку";
        if(farmDanger>0)return "Под угрозой груз на хуторе · "+Math.ceilDiv(200-farmDanger,20)+" с";
        if(!delay.isEmpty())return delay;
        return switch(phase) {
            case FARM -> (marked==0?"У руин · занято ":"Выбрано мест · ")+Integer.bitCount(aboard|marked)*2+"/4";
            case LOADING -> (marked==0?"Сержант крепит груз":"Сержант грузит")+" · "
                    +Math.ceilDiv(Math.max(1,Integer.bitCount(marked))*LOAD_TICKS-work,20)+" с";
            case OUT -> (aboard&PEOPLE)!=0?"Едем в госпиталь":"Едем на склад";
            case HOME -> "В тылу · нужен ещё один рейс";
            case BACK -> "За оставшимся грузом";
            case DONE -> "Вывоз завершён";
            case LOST -> "Обоз перехвачен";
        };
    }

    public String command(int expected,String action,boolean near,Services services) {
        if(expected!=version || finished())return "Обоз изменился. Проверьте груз.";
        if(phase==Phase.HOME && action.equals("back")) {
            if(!services.crew(true))return "Нужен возница из резерва";
            phase=Phase.BACK;
            waypoint=2;
        } else {
            if(!near)return "Подойдите к повозке на хуторе";
            if(phase!=Phase.FARM && phase!=Phase.LOADING)return "Повозка в пути";
            if(action.equals("manual") || action.equals("cancel")) {
                if(phase==Phase.LOADING)services.crew(false);
                else if(marked==0 && (action.equals("manual") || aboard==0))return "Нет поручения сержанту";
                work=marked=0;
                phase=Phase.FARM;
                if(action.equals("cancel"))aboard=0;
            } else if(phase==Phase.LOADING)return "Сначала остановите погрузку";
            else if(action.equals("send") || action.equals("help")) {
                if((aboard|marked)==0)return "Сначала выберите груз";
                if(action.equals("send") && marked!=0)return "Подтвердите погрузку или выберите «Я сам»";
                if(!services.crew(true))return "Нужен возница из резерва";
                if(action.equals("help"))phase=Phase.LOADING;
                else depart();
            } else {
                Cargo selected=null;
                for(var item:Cargo.values())if(item.name().equals(action) || item.mark().equals(action))selected=item;
                if(selected==null || selected.in(delivered|lost))return "Такого груза нет на хуторе";
                if(full() && !selected.in(aboard|marked))return "Нет двух свободных мест. Снимите другой груз.";
                if(selected.mark().equals(action)) {
                    if(selected.in(aboard))return "Груз уже на повозке";
                    marked^=selected.bit();
                } else {
                    if(marked!=0 && !selected.in(aboard))return "Сначала выберите «Я сам»";
                    aboard^=selected.bit();
                }
            }
        }
        version++;
        return status();
    }

    private void depart() { phase=Phase.OUT;waypoint=1; }

    /** One call per simulated game tick. Proximity is sampled every second, motion every second tick. */
    public void tick(long time,Services services,Consumer<String> log) {
        if(finished())return;
        if(time%20==0) {
            danger=phase!=Phase.HOME && services.exposed(x,z)?danger+20:0;
            farmDanger=waiting()!=0 && phase!=Phase.FARM && phase!=Phase.LOADING &&
                    services.exposed(X[0],Z[0])?farmDanger+20:0;
            if(farmDanger>=200) {
                lost|=waiting();
                farmDanger=0;
                log.accept("Последний обоз · противник забрал груз, оставшийся на хуторе");
                if(phase==Phase.HOME)phase=Phase.DONE;
                version++;
            }
            if(danger>=200) {
                if(staffed())services.crew(false);
                lost|=aboard;
                if(phase==Phase.FARM || phase==Phase.LOADING)lost|=waiting();
                aboard=marked=work=danger=farmDanger=0;
                delay="";
                phase=Phase.LOST;
                version++;
                log.accept("Последний обоз · противник перехватил повозку");
                return;
            }
        }
        if(danger!=0 || !staffed())return;
        if(phase==Phase.LOADING) {
            if(++work<LOAD_TICKS)return;
            work=0;
            int load=Integer.lowestOneBit(marked);
            aboard|=load;
            marked&=~load;
            if(marked==0)depart();
            version++;
            return;
        }
        if((time&1)!=0)return;
        double dx=X[waypoint]-x,dz=Z[waypoint]-z,distance=Math.hypot(dx,dz);
        if(distance>0) {
            double step=Math.min(1,.8/distance);
            double nx=x+step*dx,nz=z+step*dz;
            if(!services.clear(x,z,nx,nz)) {delay="Проезд перекрыт · освободите дорогу";return;}
            delay="";
            yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            x=nx;z=nz;
            return;
        }
        if(phase==Phase.BACK) {
            if(waypoint>0)waypoint--;
            else {
                services.crew(false);
                phase=waiting()==0?Phase.DONE:Phase.FARM;
                version++;
                log.accept("Последний обоз · повозка вернулась к руинам");
            }
            return;
        }
        if(waypoint==1)waypoint=2;
        else if(waypoint==2)waypoint=(aboard&PEOPLE)!=0?3:4;
        else if(time%20==0) {
            for(var item:Cargo.values())if(item.in(aboard)) {
                if(item.ordinal()>=2 && waypoint==3){waypoint=4;return;}
                if(!services.deliver(item)) {
                    delay=waypoint==3?"Госпиталь недоступен":"Проверьте доступ и место на складе";
                    return;
                }
                delay="";
                delivered|=item.bit();
                aboard&=~item.bit();
                log.accept("Последний обоз · "+item.label+switch(item) {
                    case FIRST -> " ждёт лечения в госпитале";
                    case SECOND -> " в госпитале";
                    case TOOLS -> " · первый инженерный ремонт вдвое быстрее";
                    case GRAIN -> " на складе крепости";
                });
                version++;
                if(aboard==0) {
                    services.crew(false);
                    phase=waiting()==0?Phase.DONE:Phase.HOME;
                }
                return;
            }
        }
    }

    public void validate() {
        if(phase==null || version<0 || delay==null || !Double.isFinite(x) || !Double.isFinite(z)
                || x<X[0] || x>X[4] || z<Z[2] || z>Z[0] || !Float.isFinite(yaw)
                || waypoint<0 || waypoint>=X.length || work<0 || work>=LOAD_TICKS || phase!=Phase.LOADING && work!=0
                || danger<0 || danger>=200 || farmDanger<0 || farmDanger>=200
                || ((aboard|delivered|lost)&~ALL)!=0 || (aboard&delivered)!=0 || (aboard&lost)!=0
                || (marked&~waiting())!=0 || marked!=0 && phase!=Phase.FARM && phase!=Phase.LOADING
                || (delivered&lost)!=0 || Integer.bitCount(aboard|marked)*2>CAPACITY
                || toolsUsed && !Cargo.TOOLS.in(delivered)
                || phase==Phase.OUT && (aboard==0 || waypoint==0)
                || (phase==Phase.BACK || phase==Phase.HOME || finished()) && aboard!=0
                || phase==Phase.LOADING && (aboard|marked)==0
                || phase==Phase.DONE && waiting()!=0 || phase==Phase.HOME && waiting()==0)
            throw new IllegalArgumentException("Повреждён маршрут последнего обоза");
    }
}
