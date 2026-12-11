package pl.lokos.core.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Statement of the server bank: every income (top-ups of the server, lost stakes, forfeited deposits) and every expense
 * (stakes paid to winners), newest first, kept in a small file (the last {@link #MAX} entries).
 */
final class BankLedger {
    enum Filter {ALL,INCOME,EXPENSE}
    record Entry(long at,String text,long cents,boolean income){}
    static final int MAX=400;
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(BankSchedule.ZONE);

    private final List<Entry> entries=new ArrayList<>();
    private final Path file;

    BankLedger(Path file){
        this.file=file;
        if(file==null||!Files.exists(file))return;
        try{entries.addAll(parse(Files.readString(file,StandardCharsets.UTF_8)));}
        catch(Exception damaged){entries.clear();}
    }
    static List<Entry> parse(String json){
        List<Entry> result=new ArrayList<>();
        JsonArray array=JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("entries");
        for(var element:array){
            JsonObject entry=element.getAsJsonObject();
            result.add(new Entry(entry.get("at").getAsLong(),entry.get("text").getAsString(),
                    entry.get("cents").getAsLong(),entry.get("income").getAsBoolean()));
        }
        return result;
    }
    static String toJson(List<Entry> list){
        JsonArray array=new JsonArray();
        for(Entry entry:list){
            JsonObject json=new JsonObject();
            json.addProperty("at",entry.at());json.addProperty("text",entry.text());
            json.addProperty("cents",entry.cents());json.addProperty("income",entry.income());
            array.add(json);
        }
        JsonObject root=new JsonObject();
        root.add("entries",array);
        return root.toString();
    }

    /** Adds one movement; returns false when it was not stored on disk (it still counts until a restart). */
    synchronized boolean add(Entry entry){
        Objects.requireNonNull(entry);
        if(entry.cents()<=0)return true;
        entries.add(entry);
        while(entries.size()>MAX)entries.remove(0);
        return save();
    }
    private boolean save(){
        if(file==null)return true;
        try{
            Path parent=file.toAbsolutePath().getParent();
            if(parent!=null)Files.createDirectories(parent);
            Path temp=file.resolveSibling(file.getFileName()+".tmp");
            Files.writeString(temp,toJson(entries),StandardCharsets.UTF_8);
            try{Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);}
            catch(java.nio.file.AtomicMoveNotSupportedException unsupported){
                Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        }catch(IOException failure){return false;}
    }
    /** Entries of the filter, newest first. */
    synchronized List<Entry> list(Filter filter){
        List<Entry> result=new ArrayList<>();
        for(int i=entries.size()-1;i>=0;i--){
            Entry entry=entries.get(i);
            if(filter==Filter.ALL||filter==Filter.INCOME==entry.income())result.add(entry);
        }
        return result;
    }
    synchronized long total(boolean income){
        long sum=0;
        for(Entry entry:entries)if(entry.income()==income)sum+=entry.cents();
        return sum;
    }
    static int pages(int size,int perPage){return Math.max(1,(size+perPage-1)/perPage);}
    static String date(long at){return DATE.format(Instant.ofEpochMilli(at));}
}
