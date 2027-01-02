package ru.lastbahmut.client.interactions;

/** A press may consume only an offer from a recent visible frame, once until release. */
public final class UseLatch<T> {
    private T shown,held;
    private long shownAt,readyAt,expires;
    private boolean down;

    public void show(T value,long now) {shown=value;shownAt=now;}
    public void hide() {shown=null;}
    public void release() {down=false;held=null;}
    public void cancel() {down=true;held=null;hide();}

    private boolean visible(T current,long now) {
        return current!=null && current.equals(shown) && now>=shownAt && now-shownAt<=300;
    }

    public boolean press(T current,long now) {
        if(down)return false;
        down=true;
        if(now<readyAt || !visible(current,now))return false;
        readyAt=now+250;
        held=current;
        expires=now+1500;
        return true;
    }

    public boolean pending() {return held!=null;}

    /** Leaving the target even for one tick cancels the gesture, including a sweep back onto it. */
    public T check(T current,long now,boolean released) {
        if(held==null || !held.equals(current) || !visible(current,now) || now>expires)held=null;
        if(!released)return null;
        T result=held;
        release();
        return result;
    }
}
