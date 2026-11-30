package pl.lokos.core.gui;

/** A half-second wave across explicitly decorative cells; no active contents are ever masked. */
final class GuiOpeningWave {
    static final int TICKS=10;
    enum Phase { DIM, WARM, GOLD, MINT, ORIGINAL }
    private GuiOpeningWave(){}

    static Phase phase(int size,int slot,int tick){
        if(size<9||size>54||size%9!=0||slot<0||slot>=size||tick<0)
            throw new IllegalArgumentException("Invalid GUI opening geometry");
        int row=slot/9,column=slot%9,maxDistance=4+size/9-1;
        int distance=Math.abs(column-4)+row;
        int delay=distance*4/Math.max(1,maxDistance);
        int local=tick-delay;
        if(local<0)return Phase.DIM;
        return switch(local){case 0->Phase.WARM;case 1->Phase.GOLD;case 2->Phase.MINT;default->Phase.ORIGINAL;};
    }
}
