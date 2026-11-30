package pl.lokos.core.config;

import java.io.IOException;
import java.nio.file.*;

/**
 * Copies legacy connection credentials to the two canonical bootstrap names.
 * Old files are NOT deleted until an independent verified SQL migration.
 */
public final class BootstrapConfigFiles {
    private BootstrapConfigFiles() {}

    public static void promote(Path folder,String oldName,String newName) throws IOException {
        if(!("MySql.json".equals(oldName)&&"DataBase.json".equals(newName))
                &&!("DiscordAuth.json".equals(oldName)&&"Discord.json".equals(newName)))
            throw new IllegalArgumentException("Unsupported connection file migration");
        Path source=folder.resolve(oldName),target=folder.resolve(newName);
        if(Files.exists(target)||Files.notExists(source))return;
        if(!Files.isRegularFile(source)||Files.isSymbolicLink(source))
            throw new IOException("Unsafe bootstrap file path: "+oldName);
        Files.createDirectories(folder);
        Path temporary=Files.createTempFile(folder,".core-bootstrap-",".tmp");
        try{
            Files.copy(source,temporary,StandardCopyOption.REPLACE_EXISTING);
            try{Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException error){Files.move(temporary,target);}
        }finally{Files.deleteIfExists(temporary);}
    }
}
