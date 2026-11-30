package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.*;

/** Separate /reply and /r entrypoint with shared secure /msg delivery rules. */
public final class ReplyCommand implements BasicCommand {
    private final PrivateMessageCommand messages;
    private final String permission;
    public ReplyCommand(PrivateMessageCommand messages){
        this(messages,"core.msg.use");
    }
    public ReplyCommand(PrivateMessageCommand messages,String permission){
        this.messages=Objects.requireNonNull(messages);
        this.permission=Objects.requireNonNull(permission);
    }
    @Override public String permission(){return permission;}
    @Override public void execute(CommandSourceStack source,String[] args){
        messages.reply(source,args,permission);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return List.of();
    }
}
