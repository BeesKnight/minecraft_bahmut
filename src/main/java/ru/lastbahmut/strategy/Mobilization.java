package ru.lastbahmut.strategy;

/** Unprojected personnel are accounts, not entities. Only a paid deployment leaves these accounts. */
public final class Mobilization {
    private int field, guard, ready, pool;
    public Mobilization(int total) {
        field=total/10;
        guard=total/15;
        ready=total/12;
        pool=total-field-guard-ready;
    }
    public int total() { return field+guard+ready+pool; }
    public int available() { return field+ready; }
    public void recover() { ready++; }
    public int guards() { return guard; }
    public int pool() { return pool; }
    public void deploy(int count,boolean garrison) {
        if(count<0 || count>(garrison?guard:available()))throw new IllegalStateException("Нет пополнения");
        if(garrison)guard-=count;
        else {
            int active=Math.min(field,count);
            field-=active;
            ready-=count-active;
        }
    }
    public void muster(int size) {
        int count=Math.min(size,pool);
        pool-=count;
        ready+=count;
        // The last available garrison may reinforce when the army has exhausted its other sources.
        if(pool==0 && available()<3) {
            ready+=guard;
            guard=0;
        }
    }
    public void validate(int remaining) {
        if(field<0 || guard<0 || ready<0 || pool<0 || (long)field+guard+ready+pool!=remaining)
            throw new IllegalArgumentException("Неверная ведомость мобилизации");
    }
    public String report() {
        return "Армия "+field+" · гарнизон "+guard+" · резерв "+ready+" · не сформировано "+pool;
    }
}
