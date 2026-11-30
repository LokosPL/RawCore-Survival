package pl.lokos.core.backup;

import com.google.gson.Gson;
import pl.lokos.core.persistence.DurableFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;

/** Signed, fsynced write-ahead journal. Before images are immutable separate files. */
public final class DeathRestoreJournal {
    private static final Gson JSON=new Gson();
    private final DurableFiles files;
    private final String prefix;
    public record Entry(UUID death,UUID target,UUID administrator,long consentedAt,String phase,String before,String expected){}
    public DeathRestoreJournal(Path root)throws IOException{this(root,"death");}
    public DeathRestoreJournal(Path root,String prefix)throws IOException{
        if(!java.util.Set.of("death","full").contains(prefix))throw new IllegalArgumentException("Invalid journal kind");
        files=new DurableFiles(root);this.prefix=prefix;
    }
    private String name(UUID death){return prefix+"-restore-"+death+".json";}
    public Entry read(UUID death)throws IOException{
        if(!files.exists(name(death)))return null;
        try{
            Entry e=JSON.fromJson(files.read(name(death)),Entry.class);
            if(e==null||!death.equals(e.death())||e.target()==null||
                    !java.util.Set.of("PREPARED","APPLYING","APPLIED","DONE").contains(e.phase()))throw new IOException("Invalid restore journal");
            return e;
        }catch(RuntimeException bad){throw new IOException("Invalid restore journal",bad);}
    }
    public Entry prepare(UUID death,UUID target,UUID administrator,byte[] before,byte[] expected)throws IOException{
        java.util.Objects.requireNonNull(administrator);long now=System.currentTimeMillis();
        String backup=prefix+"-before-"+death+"-"+UUID.randomUUID()+".json";
        files.save(backup,JSON.toJson(java.util.Map.of("death",death,"target",target,"administrator",administrator,"consentedAt",now,
                "inventory",Base64.getEncoder().encodeToString(before))));
        Entry e=new Entry(death,target,administrator,now,"PREPARED",backup,Base64.getEncoder().encodeToString(expected));
        files.save(name(death),JSON.toJson(e));return e;
    }
    public Entry phase(Entry e,String phase)throws IOException{
        Entry changed=new Entry(e.death(),e.target(),e.administrator(),e.consentedAt(),phase,e.before(),e.expected());
        files.save(name(e.death()),JSON.toJson(changed));return changed;
    }
    public byte[] expected(Entry entry)throws IOException{
        try{byte[] seal=Base64.getDecoder().decode(entry.expected());if(seal.length!=32)throw new IOException("Invalid seal");return seal;}
        catch(RuntimeException invalid){throw new IOException("Invalid seal",invalid);}
    }
}
