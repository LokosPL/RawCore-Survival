package pl.lokos.core.pass;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.lokos.core.mailbox.MailboxEntry.Kind;

class InboxRemindersTest {
    @Test void theReminderWaitsADayAndPointsAtOdbierz() {
        long now = 1_000_000L;
        var draft = InboxReminders.reminder(3, now);
        assertEquals(Kind.INBOX, draft.kind());
        assertEquals(InboxReminders.KEY, draft.key());
        assertEquals(now + 24L * 3_600_000L, draft.visibleFrom(), "nothing shows up before 24 hours have passed");
        assertEquals("/odbierz", draft.link());
        assertTrue(draft.body().contains("3 rzeczy"), draft.body());
        assertTrue(InboxReminders.reminder(1, now).body().contains("1 rzecz "), "singular");
    }
}
