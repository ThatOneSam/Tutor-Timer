package com.tutortimer;

import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.client.Notifier;
import net.runelite.client.RuneLite;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.externalplugins.ExternalPluginManager;
import net.runelite.client.ui.overlay.infobox.InfoBoxManager;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TutorTimerPluginTest
{
    private static final String RUNE_CLAIM = "You already have a staff, but Captain Harlan gives you 40 mind runes and 40 air runes to go with it.";
    private static final String ARROW_CLAIM = "You already have a shortbow, but Captain Harlan gives you 40 bronze arrows to go with it.";
    private static final String CLAIM_KEY = "lastClaim_items";
    private static final Duration EXPIRED = Duration.ofMinutes(31);

    private final Client client = mock(Client.class);
    private final ConfigManager cfg = mock(ConfigManager.class);
    private final ChatMessageManager chat = mock(ChatMessageManager.class);
    private final Notifier notifier = mock(Notifier.class);
    private final InfoBoxManager boxes = mock(InfoBoxManager.class);
    private final TutorTimerConfig config = mock(TutorTimerConfig.class, CALLS_REAL_METHODS);
    private final TutorTimerPlugin plugin = new TutorTimerPlugin();

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception
    {
        ExternalPluginManager.loadBuiltin(TutorTimerPlugin.class);
        RuneLite.main(args);
    }

    @Before
    public void injectMocks() throws Exception
    {
        questStatus(2);
        inject("client", client);
        inject("configManager", cfg);
        inject("chatMessageManager", chat);
        inject("notifier", notifier);
        inject("infoBoxManager", boxes);
        inject("config", config);
    }

    private void inject(String name, Object value) throws Exception
    {
        Field f = TutorTimerPlugin.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(plugin, value);
    }

    // What the game's quest status script returns: 2 is finished, 1 is not started, anything else is in progress.
    private void questStatus(int status)
    {
        when(client.getIntStack()).thenReturn(new int[]{status});
    }

    private void say(ChatMessageType type, String message)
    {
        ChatMessage ev = mock(ChatMessage.class);
        when(ev.getType()).thenReturn(type);
        when(ev.getMessage()).thenReturn(message);
        plugin.onChatMessage(ev);
    }

    private void refuse(String minutes)
    {
        say(ChatMessageType.DIALOG, "Captain Harlan|I've already given you some items recently. I only have so many available, "
            + "so I can't go overboard. You'll have to come back in " + minutes + ".");
    }

    private void tick()
    {
        plugin.onGameTick(new GameTick());
    }

    private void saved(String key, Instant time)
    {
        when(cfg.getConfiguration("tutortimer", key)).thenReturn(String.valueOf(time.toEpochMilli()));
    }

    private static Instant ago(Duration d)
    {
        return Instant.now().minus(d);
    }

    private void assertClaimedAgo(Duration expected)
    {
        Duration actual = Duration.between(plugin.getTimer().getClaimedAt().get(), Instant.now());
        assertTrue("claimed ago: " + actual, actual.minus(expected).abs().getSeconds() < 5);
    }

    // --- Claims ---

    @Test
    public void claim_ofAnySetStartsTimer()
    {
        for (String claim : new String[]{
            RUNE_CLAIM,
            ARROW_CLAIM,
            "Captain Harlan gives you a staff, 40 mind runes and 40 air runes.",
            "Captain Harlan gives you a shortbow and 40 bronze arrows.",
            "Captain Harlan gives you a shortsword and a shield."})
        {
            plugin.getTimer().start(ago(Duration.ofMinutes(20)));
            say(ChatMessageType.MESBOX, claim);
            assertClaimedAgo(Duration.ZERO);
        }
        verify(cfg, times(5)).setConfiguration(eq("tutortimer"), eq(CLAIM_KEY), anyString());
    }

    // Seen in game: runes, a refusal, then a first-time arrows claim four minutes into the wait.
    @Test
    public void claim_firstTimeBonusMidWaitRestartsTimer()
    {
        plugin.getTimer().start(ago(Duration.ofMinutes(4)));
        refuse("26 minutes");
        assertClaimedAgo(Duration.ofMinutes(4));

        say(ChatMessageType.MESBOX, ARROW_CLAIM);
        assertClaimedAgo(Duration.ZERO);

        refuse("30 minutes");
        assertClaimedAgo(Duration.ZERO);
    }

    @Test
    public void claim_survivesLineBreaks()
    {
        say(ChatMessageType.MESBOX, "You already have a staff, but Captain Harlan<br>gives you 40 mind<br>runes and 40 air runes to go with it.");
        assertClaimedAgo(Duration.ZERO);
    }

    @Test
    public void unrelatedMessages_startNothing()
    {
        say(ChatMessageType.MESBOX, "Captain Harlan gives you a Defence cape.");
        say(ChatMessageType.PUBLICCHAT, RUNE_CLAIM);
        say(ChatMessageType.DIALOG, "Captain Harlan|Hello again, adventurer, Is there anything I can do for you?");
        assertTrue(plugin.getTimer().isUnknown());
    }

    // --- Refusals ---

    @Test
    public void refusal_startsUnknownTimer()
    {
        refuse("21 minutes");
        assertClaimedAgo(Duration.ofMinutes(9));
        verify(cfg).setConfiguration(eq("tutortimer"), eq(CLAIM_KEY), anyString());
    }

    @Test
    public void refusal_readsNumbersWrittenAsWords()
    {
        refuse("nine minutes");
        assertClaimedAgo(Duration.ofMinutes(21));
        refuse("one minute");
        assertClaimedAgo(Duration.ofMinutes(29));
    }

    @Test
    public void refusal_readsTheChatMenuWording()
    {
        say(ChatMessageType.DIALOG, "Captain Harlan|I do have quite a few spare things, but I've already given you some recently. "
            + "I only have so many available, so I can't go overboard. You'll have to come back in 25 minutes.");
        assertClaimedAgo(Duration.ofMinutes(5));
    }

    @Test
    public void refusal_keepsMorePreciseTimer()
    {
        Instant claim = ago(Duration.ofMinutes(17).plusSeconds(30));
        plugin.getTimer().start(claim);
        refuse("13 minutes");
        assertEquals(claim, plugin.getTimer().getClaimedAt().get());
        verify(cfg, never()).setConfiguration(anyString(), anyString(), anyString());
    }

    @Test
    public void refusal_correctsWrongTimer()
    {
        plugin.getTimer().start(ago(Duration.ofMinutes(20)));
        refuse("26 minutes");
        assertClaimedAgo(Duration.ofMinutes(4));
    }

    @Test
    public void refusal_whenReadyRestartsTimer()
    {
        plugin.getTimer().start(ago(EXPIRED));
        assertTrue(plugin.getTimer().isReady());
        refuse("one minute");
        assertFalse(plugin.getTimer().isReady());
        assertClaimedAgo(Duration.ofMinutes(29));
    }

    // --- Display ---

    @Test
    public void readyAt_roundsUpToNextWholeMinute()
    {
        Instant ready = Instant.parse("2026-10-08T02:35:00Z");
        assertEquals(ready, ClaimTimer.readyAt(Instant.parse("2026-10-08T02:04:00Z")));
        assertEquals(ready, ClaimTimer.readyAt(Instant.parse("2026-10-08T02:04:05Z")));
        assertEquals(ready, ClaimTimer.readyAt(Instant.parse("2026-10-08T02:04:59.999Z")));
    }

    @Test
    public void text_followsTimerState()
    {
        ClaimTimer timer = new ClaimTimer();
        assertEquals("?", timer.getText(true));
        timer.start(ago(Duration.ofMinutes(20)));
        assertTrue(timer.getText(true).matches("1[01]:\\d{2}"));
        assertTrue(timer.getText(false).matches("1[01]m"));
        timer.start(ago(EXPIRED));
        assertEquals("Ready!", timer.getText(true));
    }

    @Test
    public void tooltip_followsTimerState()
    {
        plugin.getTimer().start(ago(Duration.ofMinutes(20)));
        assertTrue(plugin.getTooltipText().matches("Captain Harlan - 1[01]:\\d{2} remaining"));
        plugin.getTimer().start(ago(EXPIRED));
        assertEquals("Captain Harlan - Ready to claim!", plugin.getTooltipText());
    }

    @Test
    public void tooltip_mentionsQuestOnlyUntilItIsFinished()
    {
        for (int unfinished : new int[]{0, 1})
        {
            questStatus(unfinished);
            tick();
            assertEquals("Complete the quest Mudfoot's Big Adventure to claim free items from Captain Harlan",
                plugin.getTooltipText());
        }

        questStatus(2);
        tick();
        assertEquals("Captain Harlan - Claim free items to start tracking", plugin.getTooltipText());
    }

    @Test
    public void infoBox_addedOnceAndFollowsSettings()
    {
        tick();
        tick();
        verify(boxes, times(1)).addInfoBox(any());

        when(config.showWhenReady()).thenReturn(true);
        tick();
        tick();
        verify(boxes, times(1)).removeInfoBox(any());

        plugin.getTimer().start(ago(EXPIRED));
        tick();
        verify(boxes, times(2)).addInfoBox(any());

        when(config.showInfoBox()).thenReturn(false);
        tick();
        verify(boxes, times(2)).removeInfoBox(any());
    }

    @Test
    public void notification_sentOncePerCooldown()
    {
        when(config.notifyOnReady()).thenReturn(true);
        plugin.getTimer().start(ago(EXPIRED));
        tick();
        tick();
        verify(notifier, times(1)).notify("Your free items from Captain Harlan are ready to claim!");
    }

    // --- Saved state ---

    @Test
    public void load_restoresTimer()
    {
        saved(CLAIM_KEY, ago(Duration.ofMinutes(10)));
        plugin.loadClaim();
        assertClaimedAgo(Duration.ofMinutes(10));
    }

    @Test
    public void load_expiredTimerIsReadyButDoesNotNotify()
    {
        when(config.notifyOnReady()).thenReturn(true);
        saved(CLAIM_KEY, ago(EXPIRED));
        plugin.loadClaim();
        tick();
        assertTrue(plugin.getTimer().isReady());
        verify(notifier, never()).notify(anyString());
    }

    @Test
    public void load_dropsClaimWhenPluginWasSwitchedOffMidCooldown()
    {
        saved(CLAIM_KEY, ago(Duration.ofMinutes(10)));
        saved("lastShutdown", ago(Duration.ofMinutes(5)));
        plugin.loadClaim();
        assertTrue(plugin.getTimer().isUnknown());
        verify(cfg).unsetConfiguration("tutortimer", CLAIM_KEY);
    }

    @Test
    public void load_ignoresMalformedValues()
    {
        when(cfg.getConfiguration("tutortimer", CLAIM_KEY)).thenReturn("nope");
        when(cfg.getConfiguration("tutortimer", "lastShutdown")).thenReturn("nope");
        plugin.loadClaim();
        assertTrue(plugin.getTimer().isUnknown());
    }

    @Test
    public void load_removesOldTutorTimer()
    {
        saved("lastClaim", ago(Duration.ofMinutes(5)));
        plugin.loadClaim();
        assertTrue(plugin.getTimer().isUnknown());
        verify(cfg).unsetConfiguration("tutortimer", "lastClaim");
    }

    @Test
    public void startUp_survivesConfigExceptions()
    {
        doThrow(new NullPointerException("value is marked non-null but is null"))
            .when(cfg).unsetConfiguration(anyString(), anyString());
        when(cfg.getConfiguration("tutortimer", "lastClaim_items"))
            .thenReturn(String.valueOf(Instant.now().toEpochMilli()));
        plugin.startUp();
        assertFalse("the saved claim is still tracked", plugin.getTimer().isUnknown());
    }

    @Test
    public void shutDown_recordsShutdownTimeAndRemovesBox()
    {
        tick();
        plugin.shutDown();
        verify(cfg).setConfiguration(eq("tutortimer"), eq("lastShutdown"), anyString());
        verify(boxes).removeInfoBox(any());
    }

    // --- Update notice ---

    private void assertNotices(int expected)
    {
        plugin.startUp();
        tick();
        tick();
        verify(chat, times(expected)).queue(any());
    }

    @Test
    public void notice_shownOnceToExistingUsers()
    {
        saved("lastClaim", ago(Duration.ofDays(60)));
        assertNotices(1);
        verify(cfg).setConfiguration("tutortimer", "lastNotice", "2.0.0");
    }

    @Test
    public void notice_notShownToNewUsers()
    {
        assertNotices(0);
        verify(cfg).setConfiguration("tutortimer", "lastNotice", "2.0.0");
    }

    @Test
    public void notice_notShownAgain()
    {
        saved("lastClaim", ago(Duration.ofDays(60)));
        when(cfg.getConfiguration("tutortimer", "lastNotice")).thenReturn("2.0.0");
        assertNotices(0);
    }
}
