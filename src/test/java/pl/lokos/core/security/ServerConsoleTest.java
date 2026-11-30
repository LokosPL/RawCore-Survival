package pl.lokos.core.security;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import static org.junit.jupiter.api.Assertions.*;
class ServerConsoleTest {
 private CommandSender sender(Class<?> type){return (CommandSender)Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},(p,m,a)->{throw new AssertionError("Console policy must not rely on OP/permissions");});}
 @Test void acceptsBothServerConsolesButNoPlayerOrCommandBlock(){
  assertTrue(ServerConsole.is(sender(ConsoleCommandSender.class)));
  assertTrue(ServerConsole.is(sender(RemoteConsoleCommandSender.class)));
  assertFalse(ServerConsole.is(sender(Player.class)));
  assertFalse(ServerConsole.is(sender(BlockCommandSender.class)));
 }
}
