package pl.lokos.core.gui.guide;

import java.util.ArrayList;
import java.util.List;

/** One finite, centre-out reveal. Losing the target view permanently stops this session. */
final class HelpReveal {
    static final int FRAMES=5;
    private final int size;
    private int frame;
    private boolean stopped;
    HelpReveal(int size){
        if(size<9||size>54||size%9!=0)throw new IllegalArgumentException("Rozmiar poradnika.");
        this.size=size;
    }
    List<Integer> next(boolean targetStillOpen){
        if(stopped||complete())return List.of();
        if(!targetStillOpen){stop();return List.of();}
        List<Integer> slots=new ArrayList<>();
        for(int slot=0;slot<size;slot++)if(Math.abs(slot%9-4)==frame)slots.add(slot);
        frame++;
        return List.copyOf(slots);
    }
    boolean complete(){return frame==FRAMES&&!stopped;}
    boolean running(){return !stopped&&frame<FRAMES;}
    void stop(){stopped=true;}
}
