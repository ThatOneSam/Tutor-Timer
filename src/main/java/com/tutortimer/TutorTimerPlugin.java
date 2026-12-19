package com.tutortimer;

import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.client.Notifier;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.infobox.InfoBoxManager;
import net.runelite.client.util.ImageUtil;

import javax.inject.Inject;
import java.awt.Color;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

import com.google.inject.Provides;

@Slf4j
@PluginDescriptor(
    name = "Tutor Timer",
    description = "Tracks the 30-minute cooldown for claiming free weapons, runes and arrows from Captain Harlan, who replaced the Lumbridge combat tutors.",
    tags = {"magic", "ranged", "tutor", "runes", "arrows", "timer", "cooldown", "combat", "free", "lumbridge", "harlan",
        "captain", "mudfoot", "claim", "weapons", "equipment", "melee", "sword", "shield", "bow", "staff"}
)
public class TutorTimerPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "tutortimer";
    private static final String CLAIM_KEY = "lastClaim_items";
    private static final String LAST_SHUTDOWN_KEY = "lastShutdown";
    // Written by versions before 2.0.0, for the tutors that Harlan replaced.
    private static final List<String> LEGACY_KEYS = List.of("lastClaim", "lastKnownCooldown");

    private static final String NOTICE_KEY = "lastNotice";
    private static final String NOTICE_ID = "2.0.0";
    static final String NOTICE_TEXT = "Tutor Timer has been updated: it now tracks free runes and arrows from "
        + "Captain Harlan, who replaced the Lumbridge combat tutors.";

    // Every set shares one wait. Harlan also sells Defence capes, which do not start it.
    private static final Pattern CLAIM = Pattern.compile("Captain Harlan gives you (?!.*\\bcape\\b)");
    // Harlan says "13 minutes" but "nine minutes": numbers below ten are words.
    private static final List<String> NUMBER_WORDS =
        List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine");
    private static final Pattern REFUSAL = Pattern.compile(
        "already given you some .*come back in (\\d{1,2}|" + String.join("|", NUMBER_WORDS) + ") minute");

    @Provides
    TutorTimerConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(TutorTimerConfig.class);
    }

    @Inject private Client client;
    @Inject private ConfigManager configManager;
    @Inject private InfoBoxManager infoBoxManager;
    @Inject private Notifier notifier;
    @Inject private TutorTimerConfig config;
    @Inject private ChatMessageManager chatMessageManager;

    private final ClaimTimer timer = new ClaimTimer();
    private TutorTimerInfoBox infoBox;
    private boolean noticePending;
    private boolean questNeeded;

    @Override
    protected void startUp()
    {
        try
        {
            checkNotice();
            loadClaim();
        }
        catch (Exception ex)
        {
            log.error("Tutor Timer startup failed", ex);
        }
    }

    @Override
    protected void shutDown()
    {
        try
        {
            configManager.setConfiguration(CONFIG_GROUP, LAST_SHUTDOWN_KEY,
                String.valueOf(System.currentTimeMillis()));
            removeInfoBox();
        }
        catch (Exception ex)
        {
            log.error("Tutor Timer shutdown failed", ex);
        }
    }

    // --- Saved state ---

    // Only people who used an older version need the notice. Must run before the old keys are cleaned up.
    void checkNotice()
    {
        if (NOTICE_ID.equals(configManager.getConfiguration(CONFIG_GROUP, NOTICE_KEY))) return;

        noticePending = LEGACY_KEYS.stream().anyMatch(k -> configManager.getConfiguration(CONFIG_GROUP, k) != null)
            || configManager.getConfiguration(CONFIG_GROUP, LAST_SHUTDOWN_KEY) != null;
        if (!noticePending)
        {
            configManager.setConfiguration(CONFIG_GROUP, NOTICE_KEY, NOTICE_ID);
        }
    }

    // Game ticks only happen while logged in, so the chat box is there to show the message.
    void showPendingNotice()
    {
        if (!noticePending) return;

        noticePending = false;
        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(new ChatMessageBuilder().append(Color.RED, NOTICE_TEXT).build())
            .build());
        configManager.setConfiguration(CONFIG_GROUP, NOTICE_KEY, NOTICE_ID);
    }

    void loadClaim()
    {
        Optional<Instant> shutdown = readInstant(LAST_SHUTDOWN_KEY);
        readInstant(CLAIM_KEY).ifPresent(claim ->
        {
            // The plugin was switched off mid-cooldown, so it may have missed a newer claim (issue #2).
            boolean stale = shutdown
                .filter(s -> s.isAfter(claim) && s.isBefore(ClaimTimer.readyAt(claim)))
                .isPresent();
            if (stale) configManager.unsetConfiguration(CONFIG_GROUP, CLAIM_KEY);
            else timer.restore(claim);
        });

        LEGACY_KEYS.forEach(k -> configManager.unsetConfiguration(CONFIG_GROUP, k));
        configManager.unsetConfiguration(CONFIG_GROUP, LAST_SHUTDOWN_KEY);
    }

    private Optional<Instant> readInstant(String key)
    {
        String saved = configManager.getConfiguration(CONFIG_GROUP, key);
        if (saved == null) return Optional.empty();
        try
        {
            return Optional.of(Instant.ofEpochMilli(Long.parseLong(saved)));
        }
        catch (NumberFormatException e)
        {
            log.warn("Ignoring malformed timestamp '{}' for key '{}'", saved, key);
            return Optional.empty();
        }
    }

    private void saveClaim()
    {
        timer.getClaimedAt().ifPresent(claim -> configManager.setConfiguration(
            CONFIG_GROUP, CLAIM_KEY, String.valueOf(claim.toEpochMilli())));
    }

    // --- Event handlers ---

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        ChatMessageType type = event.getType();
        if (type != ChatMessageType.DIALOG && type != ChatMessageType.MESBOX) return;

        String msg = normalize(event.getMessage());
        Matcher refusal = REFUSAL.matcher(msg);

        if (CLAIM.matcher(msg).find())
        {
            // The first claim of each set can work mid-wait. It restarts the wait for everything.
            timer.start(Instant.now());
            saveClaim();
        }
        else if (refusal.find())
        {
            int word = NUMBER_WORDS.indexOf(refusal.group(1));
            if (timer.correct(word >= 0 ? word : Integer.parseInt(refusal.group(1)))) saveClaim();
        }
    }

    // Dialogue text can contain <br> where the box wraps, which would split a phrase we match on.
    private static String normalize(String msg)
    {
        return msg.replaceAll("<[^>]*>", " ").replace('\u00A0', ' ').replaceAll("\\s+", " ");
    }

    @Subscribe
    public void onGameTick(GameTick event)
    {
        showPendingNotice();
        // Only the "?" tooltip uses this, so skip the check once a claim is known.
        questNeeded = timer.isUnknown() && Quest.MUDFOOTS_BIG_ADVENTURE.getState(client) != QuestState.FINISHED;

        if (timer.takeReadyNotification() && config.notifyOnReady())
        {
            notifier.notify("Your free items from Captain Harlan are ready to claim!");
        }

        boolean visible = config.showInfoBox() && (!config.showWhenReady() || timer.isReady());
        if (!visible) removeInfoBox();
        else if (infoBox == null) addInfoBox();
    }

    private void addInfoBox()
    {
        // The game's own badge (item 22577) has blank pixels on its right, so it sits off-centre in the box.
        infoBox = new TutorTimerInfoBox(ImageUtil.loadImageResource(TutorTimerPlugin.class, "badge.png"), this);
        infoBoxManager.addInfoBox(infoBox);
    }

    private void removeInfoBox()
    {
        if (infoBox == null) return;
        infoBoxManager.removeInfoBox(infoBox);
        infoBox = null;
    }

    // --- InfoBox API ---

    ClaimTimer getTimer()
    {
        return timer;
    }

    String getTimerText()
    {
        return timer.getText(config.showSeconds());
    }

    String getTooltipText()
    {
        if (timer.isUnknown())
            return questNeeded
                ? "Complete the quest Mudfoot's Big Adventure to claim free items from Captain Harlan"
                : "Captain Harlan - Claim free items to start tracking";
        if (timer.isReady()) return "Captain Harlan - Ready to claim!";
        return "Captain Harlan - " + getTimerText() + " remaining";
    }
}
