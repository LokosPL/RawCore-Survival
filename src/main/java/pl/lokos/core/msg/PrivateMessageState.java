package pl.lokos.core.msg;

import java.util.*;

/** Snapshot ustawień graczy: UUID to klucz, nick wyłącznie do wyświetlania listy. */
public final class PrivateMessageState {
    private Set<String> disabled = new LinkedHashSet<>();
    /** Players who switched off the message sounds (/msg dzwiek wylacz); older files simply have none. */
    private Set<String> quiet = new LinkedHashSet<>();
    private Map<String,Map<String,String>> ignored = new LinkedHashMap<>();
    /** /ac msg wylacz: players cannot write private messages; the team still can. Absent in older files. */
    private boolean closed;
    /** /ac msg wylacz <nick>: UUID to nick. Absent in older files. */
    private Map<String,String> blocked = new LinkedHashMap<>();

    public Set<String> disabled(){return Collections.unmodifiableSet(disabled);}
    public Map<String,Map<String,String>> ignored(){
        // A read-only outer map alone still exposes writable nested maps,
        // allowing consumers to silently mutate privacy settings without SQL.
        Map<String,Map<String,String>> copy=new LinkedHashMap<>();
        ignored.forEach((owner,users)->copy.put(owner,Map.copyOf(users)));
        return Collections.unmodifiableMap(copy);
    }
    public boolean disabled(UUID player){return disabled.contains(player.toString());}
    public boolean quiet(UUID player){return quiet!=null&&quiet.contains(player.toString());}
    public boolean closed(){return closed;}
    public Map<String,String> blocked(){return blocked==null?Map.of():Collections.unmodifiableMap(blocked);}
    public boolean blocked(UUID player){return blocked!=null&&blocked.containsKey(player.toString());}
    public boolean ignores(UUID owner,UUID sender){
        return ignored.getOrDefault(owner.toString(),Map.of()).containsKey(sender.toString());
    }
    public Map<String,String> ignoredBy(UUID owner){
        return Collections.unmodifiableMap(ignored.getOrDefault(owner.toString(),Map.of()));
    }
    public PrivateMessageState withDisabled(UUID owner,boolean value){
        var off=new LinkedHashSet<>(disabled);
        if(value)off.add(owner.toString());else off.remove(owner.toString());
        return copy(off,ignored,quiet,closed,blocked);
    }
    public PrivateMessageState withQuiet(UUID owner,boolean value){
        var silent=new LinkedHashSet<>(quiet==null?Set.<String>of():quiet);
        if(value)silent.add(owner.toString());else silent.remove(owner.toString());
        return copy(disabled,ignored,silent,closed,blocked);
    }
    public PrivateMessageState withIgnore(UUID owner,UUID target,String name,boolean value){
        var copy=new LinkedHashMap<>(ignored);
        var users=new LinkedHashMap<>(copy.getOrDefault(owner.toString(),Map.of()));
        if(value)users.put(target.toString(),name);else users.remove(target.toString());
        if(users.isEmpty())copy.remove(owner.toString());
        else copy.put(owner.toString(),users);
        return copy(disabled,copy,quiet,closed,blocked);
    }
    public PrivateMessageState withClosed(boolean value){return copy(disabled,ignored,quiet,value,blocked);}
    public PrivateMessageState withBlocked(UUID player,String name,boolean value){
        var users=new LinkedHashMap<>(blocked());
        if(value)users.put(player.toString(),name);else users.remove(player.toString());
        return copy(disabled,ignored,quiet,closed,users);
    }
    private static PrivateMessageState copy(Set<String> disabled,Map<String,Map<String,String>> ignored,Set<String> quiet,
                                            boolean closed,Map<String,String> blocked){
        PrivateMessageState next=new PrivateMessageState();
        next.disabled=new LinkedHashSet<>(disabled);
        next.quiet=new LinkedHashSet<>(quiet==null?Set.<String>of():quiet);
        next.ignored=new LinkedHashMap<>(ignored);
        next.closed=closed;
        next.blocked=new LinkedHashMap<>(blocked==null?Map.<String,String>of():blocked);
        next.validate();
        return next;
    }
    public void validate(){
        if(disabled==null || ignored==null || disabled.size()>100000 || ignored.size()>100000)
            throw new IllegalArgumentException("PrivateMessagesState.json: nieprawidłowy stan.");
        for(String uuid:disabled)validUuid(uuid);
        // "quiet" is absent in files written before message sounds existed (Gson leaves the initializer then).
        if(quiet!=null){
            if(quiet.size()>100000)throw new IllegalArgumentException("PrivateMessagesState.json: nieprawidłowy stan.");
            for(String uuid:quiet)validUuid(uuid);
        }
        if(blocked!=null){
            if(blocked.size()>10000)throw new IllegalArgumentException("PrivateMessagesState.json: nieprawidłowy stan.");
            blocked.forEach((uuid,name)->{
                validUuid(uuid);
                if(name==null||!name.matches("[A-Za-z0-9_]{1,16}"))
                    throw new IllegalArgumentException("PrivateMessagesState.json: błędna nazwa gracza.");
            });
        }
        for(var entry:ignored.entrySet()){
            validUuid(entry.getKey());
            if(entry.getValue()==null || entry.getValue().size()>10000)
                throw new IllegalArgumentException("PrivateMessagesState.json: zbyt długa lista ignorowanych.");
            for(var subject:entry.getValue().entrySet()){
                validUuid(subject.getKey());
                if(subject.getValue()==null || !subject.getValue().matches("[A-Za-z0-9_]{1,16}"))
                    throw new IllegalArgumentException("PrivateMessagesState.json: błędna nazwa gracza.");
            }
        }
    }
    private static void validUuid(String value){
        try {UUID.fromString(value);}
        catch(RuntimeException ex){throw new IllegalArgumentException(
                "PrivateMessagesState.json: nieprawidłowy UUID.",ex);}
    }
}
