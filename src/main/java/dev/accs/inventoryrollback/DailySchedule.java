package dev.accs.inventoryrollback;

import java.time.*;

final class DailySchedule {
    private DailySchedule() {}
    /** Current local date becomes due at its midnight; missed dates coalesce into one honest catch-up. */
    static LocalDate due(Instant now, LocalDate completed) {
        LocalDate today=now.atZone(SnapshotStore.ZONE).toLocalDate();
        return completed==null || completed.isBefore(today)?today:null;
    }
}
