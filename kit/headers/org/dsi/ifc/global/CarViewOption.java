package org.dsi.ifc.global;

/** Add getReason() to the older compile-only header used by Start/Stop. */
public class CarViewOption {
    public int state,reason;
    public int getState(){return state;}
    public int getReason(){return reason;}
}
