package pl.lokos.core.rtp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/**
 * Persistent private key. Refuse a corrupt or replaced key instead of silently
 * rotating it (which would invalidate existing signed pad items).
 * Call on plugin startup, never inside a Paper event callback.
 */
public final class RtpPadSigningKey {
    private RtpPadSigningKey(){}
    private static final Set<PosixFilePermission> PRIVATE=EnumSet.of(
            PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE);
    public static byte[] loadOrCreate(Path directory)throws IOException {
        if(directory==null||Files.isSymbolicLink(directory))
            throw new IOException("Unsafe signing-key directory");
        Files.createDirectories(directory);
        Path file=pl.lokos.core.config.CoreFileLayout.internal(directory,"rtp-pad-secret.bin");
        if(Files.isSymbolicLink(file))throw new IOException("Symlink RTP key");
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)){
            byte[] fresh=new byte[32];
            new SecureRandom().nextBytes(fresh);
            try{
                boolean posix=Files.getFileStore(directory).supportsFileAttributeView("posix");
                try(SeekableByteChannel channel=posix
                    ?Files.newByteChannel(file,
                        Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,
                                StandardOpenOption.DSYNC),
                        PosixFilePermissions.asFileAttribute(PRIVATE))
                    :Files.newByteChannel(file,
                        Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,
                                StandardOpenOption.DSYNC))){
                    ByteBuffer buf=ByteBuffer.wrap(fresh);
                    while(buf.hasRemaining())channel.write(buf);
                }
            }catch(FileAlreadyExistsException concurrent) {
                // Concurrent bootstrap wins; validate precisely the existing key.
            }finally {Arrays.fill(fresh,(byte)0);}
        }
        if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                ||Files.size(file)!=32)throw new IOException("Missing or invalid RTP key");
        if(Files.getFileStore(file).supportsFileAttributeView("posix")){
            Set<PosixFilePermission> perms=Files.getPosixFilePermissions(file,LinkOption.NOFOLLOW_LINKS);
            if(!PRIVATE.containsAll(perms))
                throw new IOException("RTP key is accessible to group or others");
        }
        byte[] secret=Files.readAllBytes(file);
        if(secret.length!=32)throw new IOException("RTP key changed while loading");
        return secret;
    }
}
