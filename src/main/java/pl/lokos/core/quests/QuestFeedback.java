package pl.lokos.core.quests;

/** Short local cues. Menu polling and progress ticks never call these sounds. */
public final class QuestFeedback {
    private QuestFeedback(){}
    public enum Cue { NAVIGATE,TALK,JOIN,ACCEPT,PROGRESS,READY,COMPLETE,BONUS,MASTER,LATE,DEADLINE,EXIT }
    public record SoundSpec(String key,float volume,float pitch,boolean quiet){}
    /** Most urgent newly crossed boundary; -1 means silence. No per-tick sound. */
    public static long deadlineCrossing(long previous,long current){
        for(long threshold:new long[]{0,60_000,900_000,3_600_000})if(previous>threshold&&current<=threshold)return threshold;
        return -1;
    }
    public static SoundSpec opening(QuestCatalog.Patron patron){return new SoundSpec(switch(patron){
        case FARMER->"minecraft:item.hoe.till";
        case DRWAL->"minecraft:block.wood.place";
        case GORNIK->"minecraft:block.stone.place";
        case KOWAL->"minecraft:block.anvil.place";
        case KARTOGRAF->"minecraft:item.book.page_turn";
        case WEDKARZ->"minecraft:entity.fishing_bobber.throw";
    },patron==QuestCatalog.Patron.KOWAL?0.18f:0.30f,1.15f,true);}
    public static SoundSpec sound(Cue cue){return switch(cue){
        case JOIN->new SoundSpec("minecraft:block.note_block.pling",0.4f,1.25f,false);
        case ACCEPT->new SoundSpec("minecraft:item.book.page_turn",0.5f,1.25f,false);
        case PROGRESS->new SoundSpec("minecraft:block.note_block.bell",0.3f,1.4f,false);
        case DEADLINE->new SoundSpec("minecraft:block.note_block.hat",0.45f,0.85f,false);
        case EXIT->new SoundSpec("minecraft:block.note_block.bass",0.4f,0.8f,false);
        case NAVIGATE->new SoundSpec("minecraft:ui.button.click",0.18f,1.15f,true);
        case TALK->new SoundSpec("minecraft:entity.villager.ambient",0.22f,0.95f,true);
        case READY->new SoundSpec("minecraft:entity.experience_orb.pickup",0.38f,1.35f,false);
        case COMPLETE->new SoundSpec("minecraft:entity.player.levelup",0.35f,1.20f,false);
        case BONUS->new SoundSpec("minecraft:block.amethyst_block.chime",0.40f,1.30f,false);
        case MASTER->new SoundSpec("minecraft:ui.toast.challenge_complete",0.40f,1.05f,false);
        case LATE->new SoundSpec("minecraft:entity.villager.no",0.25f,0.85f,false);
    };}
}
