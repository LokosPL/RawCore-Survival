package pl.lokos.core.diagnostics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * Turns Paper's own anti-xray on, from Core's onLoad (before the worlds are created):
 * <ul>
 *   <li>{@code config/paper-world-defaults.yml}: enabled, engine-mode 2 (fake ores everywhere for an X-ray user);</li>
 *   <li>each existing per-world {@code paper-world.yml}: the same for the overworld, Nether ores and Nether rock for
 *       Nether-type worlds, off for the End (no ores there, no CPU spent). Per-world files are read when a world is
 *       created, so the change works on this very start; the defaults file is read by Paper earlier and covers
 *       worlds created later.</li>
 * </ul>
 * Only the {@code anticheat → anti-xray} keys are touched, line by line, so Paper's comments and every other setting
 * stay as they are. The first change of a file keeps a {@code .core-backup} copy next to it.
 */
public final class AntiXrayConfigurator {
    public enum Kind { OVERWORLD, NETHER, END }
    private AntiXrayConfigurator(){}

    static Map<String,String> values(Kind kind){
        Map<String,String> values=new LinkedHashMap<>();
        switch(kind){
            case END -> values.put("enabled","false");
            case NETHER -> {
                values.put("enabled","true");values.put("engine-mode","2");
                values.put("hidden-blocks","[ancient_debris, nether_gold_ore, nether_quartz_ore]");
                values.put("replacement-blocks","[basalt, blackstone, gravel, netherrack, soul_sand, soul_soil]");
                values.put("max-block-height","128");
            }
            case OVERWORLD -> {values.put("enabled","true");values.put("engine-mode","2");}
        }
        return values;
    }

    /** Applies to the defaults file and the per-world files; returns a one-line report for the console. */
    public static String apply(Path serverRoot,Path levelDirectory,Logger log){
        List<String> changed=new ArrayList<>();
        try{
            if(patchFile(serverRoot.resolve("config").resolve("paper-world-defaults.yml"),values(Kind.OVERWORLD),true))changed.add("paper-world-defaults.yml");
        }catch(IOException|RuntimeException failure){log.warning("Anti-xray: nie zmieniono config/paper-world-defaults.yml: "+failure.getMessage());}
        Path dimensions=levelDirectory==null?null:levelDirectory.resolve("dimensions");
        if(dimensions!=null&&Files.isDirectory(dimensions,LinkOption.NOFOLLOW_LINKS)){
            try(var namespaces=Files.newDirectoryStream(dimensions,Files::isDirectory)){
                for(Path namespace:namespaces){
                    if(namespace.getFileName().toString().equals("core"))continue; // authentication void: nothing to hide
                    try(var worlds=Files.newDirectoryStream(namespace,Files::isDirectory)){
                        for(Path world:worlds){
                            Path file=world.resolve("paper-world.yml");
                            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))continue;
                            try{if(patchFile(file,values(kind(world.getFileName().toString())),false))changed.add(namespace.getFileName()+"/"+world.getFileName());}
                            catch(IOException|RuntimeException failure){log.warning("Anti-xray: nie zmieniono "+file+": "+failure.getMessage());}
                        }
                    }
                }
            }catch(IOException failure){log.warning("Anti-xray: nie odczytano wymiarów świata: "+failure.getMessage());}
        }
        return changed.isEmpty()?"Anti-xray Paper: ustawienia były już włączone.":"Anti-xray Paper: włączono w "+String.join(", ",changed)+".";
    }
    static Kind kind(String folder){
        String name=folder.toLowerCase(Locale.ROOT);
        if(name.contains("end"))return Kind.END;
        if(name.contains("nether"))return Kind.NETHER;
        return Kind.OVERWORLD;
    }
    /** For the defaults file only the switch and mode are enforced; its block lists keep Paper's values. */
    private static boolean patchFile(Path file,Map<String,String> values,boolean defaults)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return false;
        if(Files.isSymbolicLink(file))throw new IOException("symlink");
        String before=Files.readString(file,StandardCharsets.UTF_8);
        String after=patch(before,values);
        if(after.equals(before))return false;
        Path backup=file.resolveSibling(file.getFileName()+".core-backup");
        if(!Files.exists(backup,LinkOption.NOFOLLOW_LINKS))Files.writeString(backup,before,StandardCharsets.UTF_8);
        Path temporary=Files.createTempFile(file.getParent(),"anti-xray-",".tmp");
        try{
            Files.writeString(temporary,after,StandardCharsets.UTF_8);
            try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
        return true;
    }

    /** Sets {@code anticheat.anti-xray.<key>} for every entry, keeping all other lines; values are YAML scalars or flow lists. */
    static String patch(String yaml,Map<String,String> values){
        List<String> lines=new ArrayList<>(Arrays.asList(yaml.split("\n",-1)));
        boolean trailingNewline=yaml.endsWith("\n");
        if(trailingNewline)lines.removeLast();
        int anticheat=find(lines,0,lines.size(),0,"anticheat");
        if(anticheat<0){lines.add("anticheat:");anticheat=lines.size()-1;}
        int end=blockEnd(lines,anticheat,0);
        int xray=find(lines,anticheat+1,end,2,"anti-xray");
        if(xray<0){lines.add(anticheat+1,"  anti-xray:");xray=anticheat+1;}
        for(var entry:values.entrySet()){
            int xrayEnd=blockEnd(lines,xray,2);
            int key=find(lines,xray+1,xrayEnd,4,entry.getKey());
            String line="    "+entry.getKey()+": "+entry.getValue();
            if(key<0){lines.add(xrayEnd,line);continue;}
            String current=lines.get(key).strip();
            int valueEnd=valueEnd(lines,key,4);
            boolean same=current.equals(entry.getKey()+": "+entry.getValue())&&valueEnd==key+1;
            if(same)continue;
            for(int i=valueEnd-1;i>key;i--)lines.remove(i);
            lines.set(key,line);
        }
        return String.join("\n",lines)+(trailingNewline?"\n":"");
    }
    private static int indent(String line){int i=0;while(i<line.length()&&line.charAt(i)==' ')i++;return i;}
    private static boolean content(String line){String s=line.strip();return !s.isEmpty()&&!s.startsWith("#");}
    private static int find(List<String> lines,int from,int to,int indent,String key){
        for(int i=from;i<to;i++){
            String line=lines.get(i);
            if(content(line)&&indent(line)==indent&&line.strip().matches(java.util.regex.Pattern.quote(key)+":(\\s.*)?"))return i;
        }
        return -1;
    }
    /** First line after {@code start} that belongs to a shallower or equal block (comments and blanks stay inside). */
    private static int blockEnd(List<String> lines,int start,int indent){
        int last=start+1;
        for(int i=start+1;i<lines.size();i++){
            String line=lines.get(i);
            if(!content(line))continue;
            if(indent(line)<=indent)return last;
            last=i+1;
        }
        return Math.max(last,start+1);
    }
    /** End of a key's value: deeper lines, or block-list items written at the key's own indent ("    - x"). */
    private static int valueEnd(List<String> lines,int key,int indent){
        int i=key+1;
        while(i<lines.size()){
            String line=lines.get(i);
            if(!content(line)){i++;continue;}
            int at=indent(line);
            if(at>indent||(at==indent&&line.strip().startsWith("- ")))i++;
            else break;
        }
        // Do not swallow blank/comment lines that follow the value.
        while(i>key+1&&!content(lines.get(i-1)))i--;
        return i;
    }
}
