package pl.lokos.core.backup;

import org.bukkit.inventory.ItemStack;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

import static java.nio.file.StandardOpenOption.*;

/**
 * An on-disk, durable drop-escrow receipt complements the SQL death record.
 * The receipt is committed only AFTER actual death drops were suppressed.
 * Normal-drop history uses a separate durable SQL outbox; custody is only asserted for escrow.
 * NEVER open or mutate Minecraft ItemStacks outside the Paper main thread.
 */
public final class DeathEscrowReceipt {
    private static final int MAGIC=0x43534532; // CSE2
    private static final int MAX=16*1024*1024;
    private final Path directory;

    public DeathEscrowReceipt(Path pluginData)throws IOException {
        Objects.requireNonNull(pluginData);
        if(Files.isSymbolicLink(pluginData))throw new IOException("Unsafe Core directory");
        directory=pl.lokos.core.config.CoreFileLayout.internalDirectory(
                pluginData,"backup-escrow");
        if(Files.isSymbolicLink(directory))throw new IOException("Escrow link refused");
        Files.createDirectories(directory);
    }
    public record Prepared(UUID id,Path staged,Path committed) {}
    private Path path(UUID id,String suffix){return directory.resolve(id+suffix);}

    public Prepared prepare(DeathRecordRepository.Capture capture)throws IOException {
        return prepare(capture,".escrow");
    }
    /** Durable outbox for EVERY death, including normal drops and keepInventory. */
    public void history(DeathRecordRepository.Capture capture)throws IOException{
        Path saved=path(capture.id(),".history");
        if(Files.exists(saved)){
            var previous=read(saved);
            if(!previous.player().equals(capture.player())||!MessageDigest.isEqual(previous.inventoryBytes(),capture.inventoryBytes()))throw new IOException("History collision");
            return;
        }
        activate(prepare(capture,".history"));
    }
    private Prepared prepare(DeathRecordRepository.Capture capture,String suffix)throws IOException{
        Objects.requireNonNull(capture);
        if(capture.inventoryBytes().length>MAX)throw new IOException("Inventory too large");
        if(Files.exists(path(capture.id(),".escrow"))||
                Files.exists(path(capture.id(),".claimed")))
            throw new IOException("Duplicate escrow receipt");
        Path temp=Files.createTempFile(directory,"pending-", ".tmp");
        try {
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            try(DataOutputStream out=new DataOutputStream(buffer)){
                out.writeInt(MAGIC);
                out.writeUTF(capture.id().toString());
                out.writeUTF(capture.player().toString());
                out.writeUTF(capture.playerName());
                out.writeLong(capture.occurredAt());
                out.writeUTF(capture.world().toString());
                out.writeUTF(capture.worldName());
                out.writeInt(capture.x());out.writeInt(capture.y());out.writeInt(capture.z());
                out.writeUTF(capture.cause());
                out.writeBoolean(capture.killerType()!=null);
                if(capture.killerType()!=null)out.writeUTF(capture.killerType());
                out.writeBoolean(capture.killerName()!=null);
                if(capture.killerName()!=null)out.writeUTF(capture.killerName());
                out.writeBoolean(capture.keepInventory());
                out.writeInt(capture.itemSlots());
                byte[] bytes=capture.inventoryBytes();
                out.writeInt(bytes.length);out.write(bytes);
            }
            byte[] data=buffer.toByteArray();
            if(data.length>MAX+8192)throw new IOException("Escrow exceeds size bound");
            try(FileChannel ch=FileChannel.open(temp,WRITE,TRUNCATE_EXISTING)){
                ByteBuffer b=ByteBuffer.wrap(data);
                while(b.hasRemaining())ch.write(b);
                ch.force(true);
            }
            return new Prepared(capture.id(),temp,path(capture.id(),suffix));
        }catch(Exception ex){
            Files.deleteIfExists(temp);
            throw ex instanceof IOException io?io:new IOException("Escrow write failed",ex);
        }
    }
    /** Call strictly after PlayerDeathEvent drops have been cleared. */
    public void activate(Prepared receipt)throws IOException {
        Files.move(receipt.staged(),receipt.committed(),
                StandardCopyOption.ATOMIC_MOVE);
    }
    /** Cancel a pending receipt when a later death listener changed the drops. */
    public void discard(Prepared receipt){
        try{Files.deleteIfExists(receipt.staged());}
        catch(IOException error){java.util.logging.Logger.getLogger("RawCore").log(java.util.logging.Level.WARNING,"Nie usunięto anulowanego pokwitowania śmierci "+receipt.staged()+".",error);}
    }

    public boolean matches(UUID death,UUID player,byte[] bytes){
        try{
            if(death==null||player==null||bytes==null)return false;
            DeathRecordRepository.Capture stored=read(path(death,".escrow"));
            return !stored.keepInventory()&&death.equals(stored.id())&&player.equals(stored.player())&&
                    MessageDigest.isEqual(bytes,stored.inventoryBytes());
        }catch(IOException|RuntimeException invalid){return false;}
    }
    /** SQL restore must be reserved before irrevocably claiming local receipt. */
    /**
     * Post-SQL cosmetic custody marker only. Never delete .escrow or .claimed.
     * An interrupted rename is harmless: SQL LOST_FOUND is authoritative
     * and the replay scanner cannot restore ESCROWED over a closed record.
     */
    public void movedToLostFound(UUID death)throws IOException{
        Path source=path(death,".escrow"),archived=path(death,".lost-found");
        if(Files.isRegularFile(archived,LinkOption.NOFOLLOW_LINKS)
                &&Files.notExists(source,LinkOption.NOFOLLOW_LINKS))return;
        if(Files.isSymbolicLink(source)||Files.isSymbolicLink(archived))
            throw new IOException("Symlink escrow death transfer");
        Files.move(source,archived,StandardCopyOption.ATOMIC_MOVE);
    }
    public void claimed(UUID death)throws IOException{
        Files.move(path(death,".escrow"),path(death,".claimed"),
                StandardCopyOption.ATOMIC_MOVE);
    }
    private static DeathRecordRepository.Capture read(Path file)throws IOException {
        if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                ||Files.size(file)>MAX+8192)throw new IOException("Unsafe receipt");
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))){
            if(in.readInt()!=MAGIC)throw new IOException("Unknown escrow format");
            UUID id=UUID.fromString(in.readUTF());
            UUID owner=UUID.fromString(in.readUTF());
            String name=in.readUTF();
            long time=in.readLong();
            UUID world=UUID.fromString(in.readUTF());
            String worldName=in.readUTF();
            int x=in.readInt(),y=in.readInt(),z=in.readInt();
            String cause=in.readUTF();
            String killerType=in.readBoolean()?in.readUTF():null;
            String killerName=in.readBoolean()?in.readUTF():null;
            boolean keep=in.readBoolean();
            int slots=in.readInt();
            int size=in.readInt();
            if(size<=0||size>MAX)throw new IOException("Invalid escrow length");
            byte[] content=new byte[size];
            in.readFully(content);
            if(in.read()!=-1)throw new IOException("Unexpected receipt bytes");
            return new DeathRecordRepository.Capture(id,owner,name,time,world,
                    worldName,x,y,z,cause,killerType,killerName,keep,slots,content);
        }catch(RuntimeException invalid){throw new IOException("Corrupt receipt",invalid);}
    }
    /** Recover completed local receipts after an SQL outage, without any drops. */
    public void reconcile(DeathRecordRepository repository){
        try(Stream<Path> files=Files.list(directory)){
            files.filter(p->p.getFileName().toString().matches(".*\\.(escrow|history)"))
                    .limit(10000).forEach(path->{
                        try{
                            var capture=read(path);
                            if(path.getFileName().toString().endsWith(".escrow"))repository.recordEscrow(capture).join();
                            else {repository.record(capture).join();Files.deleteIfExists(path);}
                        }catch(Exception error){
                            // Keep on-disk receipt and retry after services recover.
                            java.util.logging.Logger.getLogger("RawCore").log(java.util.logging.Level.WARNING,"Pokwitowanie śmierci "+path.getFileName()+" zostaje na dysku do ponownej próby.",error);
                        }
                    });
        }catch(IOException error){java.util.logging.Logger.getLogger("RawCore").log(java.util.logging.Level.SEVERE,"Nie odczytano katalogu pokwitowań śmierci; przedmioty graczy mogą czekać na odzyskanie.",error);}
    }

    /** Exact item multiset: never escrow part of a death inventory. */
    public static boolean allDropsMatch(ItemStack[] storage,ItemStack[] armor,
                                        ItemStack[] extra,List<ItemStack> drops){
        Map<String,Long> original=new HashMap<>(),actual=new HashMap<>();
        try{
            for(ItemStack[] group:new ItemStack[][]{storage,armor,extra})
                for(ItemStack item:group)add(original,item);
            for(ItemStack item:drops)add(actual,item);
        }catch(RuntimeException badItem){return false;}
        return !original.isEmpty()&&original.equals(actual);
    }
    private static void add(Map<String,Long> bag,ItemStack item){
        if(item==null||item.getType().isAir())return;
        ItemStack one=item.clone();
        one.setAmount(1);
        String key=Base64.getEncoder().encodeToString(one.serializeAsBytes());
        bag.merge(key,(long)item.getAmount(),Long::sum);
    }
}
