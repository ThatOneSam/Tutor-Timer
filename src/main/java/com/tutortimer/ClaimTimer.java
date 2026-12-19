package com.tutortimer;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Cooldown state for Captain Harlan's free items. */
class ClaimTimer
{
    static final Duration COOLDOWN = Duration.ofMinutes(30);

    private Optional<Instant> claimedAt = Optional.empty();
    private boolean notified;

    // The game counts whole clock minutes: a claim at 2:04:05 is ready at 2:35:00, not 2:34:05 (issue #7).
    static Instant readyAt(Instant claimTime)
    {
        return claimTime.truncatedTo(ChronoUnit.MINUTES).plus(COOLDOWN).plus(1, ChronoUnit.MINUTES);
    }

    Optional<Instant> getClaimedAt()
    {
        return claimedAt;
    }

    void start(Instant claimTime)
    {
        claimedAt = Optional.of(claimTime);
        notified = false;
    }

    // A timer that ran out while the client was closed should not notify on the next login.
    void restore(Instant claimTime)
    {
        start(claimTime);
        notified = isReady();
    }

    private static Duration stated(int minutes)
    {
        return Duration.ofMinutes(Math.max(1, minutes));
    }

    /** True if this timer is running and within a minute of the whole minutes Harlan stated. */
    boolean agreesWith(int statedMinutes)
    {
        if (isUnknown() || isReady()) return false;
        Duration tracked = Duration.between(Instant.now(), readyAt(claimedAt.get()));
        return tracked.minus(stated(statedMinutes)).abs().compareTo(Duration.ofMinutes(1)) <= 0;
    }

    /** Applies the whole minutes Harlan stated. Returns false if our own, more precise timer already agrees. */
    boolean correct(int statedMinutes)
    {
        if (agreesWith(statedMinutes)) return false;
        start(Instant.now().plus(stated(statedMinutes)).minus(COOLDOWN));
        return true;
    }

    boolean isUnknown()
    {
        return claimedAt.isEmpty();
    }

    boolean isReady()
    {
        return claimedAt.map(t -> !Instant.now().isBefore(readyAt(t))).orElse(false);
    }

    /** True once per cooldown, when it runs out. */
    boolean takeReadyNotification()
    {
        if (notified || !isReady()) return false;
        notified = true;
        return true;
    }

    String getText(boolean showSeconds)
    {
        if (isUnknown()) return "?";

        Duration remaining = Duration.between(Instant.now(), readyAt(claimedAt.get()));
        if (remaining.isNegative() || remaining.isZero()) return "Ready!";

        return showSeconds
            ? String.format("%d:%02d", remaining.toMinutes(), remaining.getSeconds() % 60)
            : String.format("%dm", remaining.toMinutes());
    }
}
