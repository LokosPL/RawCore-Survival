package pl.lokos.core.commands.admin;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class EditionCommandMovedTest {
    private static String[] args(String line) { return line.split(" "); }

    @Test void entryAndStartAreManagedOnlyFromTheLobby() {
        assertTrue(CoreCommand.lobbyManaged(args("edycja tryb budowa")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja termin 19.12.2026 17:00")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja przerwa 18:00")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja tester dodaj Gracz")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja nowa 19.12.2026 17:00")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja nowa anuluj")));
        assertTrue(CoreCommand.lobbyManaged(args("edycja beta 01.12.2026 17:00")));
    }

    @Test void technicalConsoleOperationsStay() {
        assertFalse(CoreCommand.lobbyManaged(args("edycja status")));
        assertFalse(CoreCommand.lobbyManaged(args("edycja backup")));
        assertFalse(CoreCommand.lobbyManaged(args("edycja nowa")));
        assertFalse(CoreCommand.lobbyManaged(args("edycja nowa potwierdz abc")));
        assertFalse(CoreCommand.lobbyManaged(args("edycja beta podania")));
    }
}
