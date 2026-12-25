package pl.lokos.core.diagnostics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Paper blocks the vanilla ways of copying items (rails, carpets and TNT with pistons, sand in the End portal, tripwire
 * hooks) unless somebody switches them on in {@code config/paper-global.yml → unsupported-settings}. With an economy
 * nobody may: a switch found on is turned off, only that line, with a copy of the file next to it. Paper reads the file
 * before the plugins, so the change works from the next start.
 */
public final class DupeSettings {
    static final Set<String> SWITCHES=new LinkedHashSet<>(List.of("allow-piston-duplication","allow-headless-pistons",
            "allow-permanent-block-break-exploits","allow-unsafe-end-portal-teleportation",
            "allow-tripwire-disarming-exploits","skip-tripwire-hook-placement-validation","allow-grindstone-overstacking"));
    private DupeSettings(){}

    /** One line for the console; a leading "!" marks a warning. */
    public static String apply(Path serverRoot)throws IOException{
        Path file=serverRoot.resolve("config").resolve("paper-global.yml");
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return "Kopiowanie przedmiotów: Paper nie ma jeszcze pliku paper-global.yml, działają bezpieczne ustawienia domyślne.";
        String before=Files.readString(file,StandardCharsets.UTF_8);
        List<String> off=new ArrayList<>();String after=patch(before,off);
        if(off.isEmpty())return "Kopiowanie przedmiotów: sposoby znane z gry są w Paper zablokowane.";
        Path backup=file.resolveSibling(file.getFileName()+".core-backup");
        if(!Files.exists(backup,LinkOption.NOFOLLOW_LINKS))Files.copy(file,backup,StandardCopyOption.COPY_ATTRIBUTES); // it holds the proxy secret: same rights
        Path temporary=Files.createTempFile(file.getParent(),"dupe-",".tmp");
        try{
            Files.writeString(temporary,after,StandardCharsets.UTF_8);
            try{var rights=Files.getPosixFilePermissions(file);Files.setPosixFilePermissions(temporary,rights);}catch(UnsupportedOperationException windows){/* no POSIX rights there */}
            try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
        return "!Kopiowanie przedmiotów: w config/paper-global.yml włączone było "+String.join(", ",off)+". Core to wyłączył. Zrestartuj serwer jeszcze raz, żeby zadziałało.";
    }
    /** Only the switches under unsupported-settings that are on; every other line stays as it was. */
    static String patch(String yaml,List<String> off){
        String[] lines=yaml.split("\n",-1);boolean inside=false;
        for(int i=0;i<lines.length;i++){
            String line=lines[i],text=line.strip();
            if(text.isEmpty()||text.startsWith("#"))continue;
            if(!Character.isWhitespace(line.charAt(0))){inside=text.startsWith("unsupported-settings:");continue;}
            int colon=text.indexOf(':');
            if(!inside||colon<0||!SWITCHES.contains(text.substring(0,colon)))continue;
            String value=text.substring(colon+1).split("#",2)[0].strip();
            if(!value.equalsIgnoreCase("true"))continue;
            off.add(text.substring(0,colon));
            lines[i]=line.substring(0,line.indexOf(text))+text.substring(0,colon)+": false";
        }
        return String.join("\n",lines);
    }
}
