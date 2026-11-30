package pl.lokos.core.security;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * Diagnostics only: multiple downloaded Core jars commonly have suffixes
 * such as "(5)" and make operators accidentally restart an obsolete version.
 * Never delete or modify any jar without explicit operator approval.
 */
public final class CoreStartupJarAudit {
    private CoreStartupJarAudit(){}
    public static boolean candidate(String fileName){
        if(fileName==null)return false;
        String name=fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".jar")
                &&(name.startsWith("rawcore")||name.equals("core.jar")
                    ||name.startsWith("core-")||name.startsWith("core("));
    }
    public static List<String> discover(Path directory)throws IOException{
        if(directory==null||!Files.isDirectory(directory))return List.of();
        try(var files=Files.list(directory)){
            return files.filter(path->Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))
                    .map(path->path.getFileName().toString())
                    .filter(CoreStartupJarAudit::candidate)
                    .sorted().limit(20).toList();
        }
    }
    public static void warn(Path pluginDirectory,Logger log){
        try{
            List<String> copies=discover(pluginDirectory);
            if(copies.size()>1)
                log.severe("MOŻLIWE ZDUPLIKOWANE JAR-y Core/"+pl.lokos.core.config.GeneralConfig.active().serverName()+" w plugins: "
                        +copies+". Pozostaw JEDEN aktywny, zgodny z serwerem "
                        +"po wykonaniu backupu. Nie ruszaj plików podpisów HMAC ani SQL.");
        }catch(IOException error){
            log.warning("Nie udało się sprawdzić duplikatów "+pl.lokos.core.config.GeneralConfig.active().serverName()+": "+error.getMessage());
        }
    }
}
