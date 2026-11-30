package pl.lokos.core.security;
import org.bukkit.command.*;
/** Genuine local or authenticated RCON console; command blocks and players are excluded. */
public final class ServerConsole {
 private ServerConsole(){}
 public static boolean is(CommandSender sender){return sender instanceof ConsoleCommandSender||sender instanceof RemoteConsoleCommandSender;}
}
