package space.linuxct.teleforward.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import space.linuxct.teleforward.data.db.dao.PendingLinkResolutionDao
import space.linuxct.teleforward.data.db.entity.PendingLinkResolutionEntity
import space.linuxct.teleforward.data.link.LinkResolver
import space.linuxct.teleforward.data.settings.NotificationConsentRepository
import space.linuxct.teleforward.data.telegram.RemoteActionKeyboards
import space.linuxct.teleforward.data.telegram.SendResult
import space.linuxct.teleforward.data.telegram.TelegramSender
import space.linuxct.teleforward.util.NotificationAccess
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * The background half of the magic-link feature: an edit-after-send fallback. When
 * [DeliveryWorker]'s first (synchronous, ~12s-bounded) resolve attempt missed, the item was still
 * forwarded immediately WITHOUT a link and a [PendingLinkResolutionEntity] persisted. This worker
 * re-resolves the video from the persisted (channelId, title) — a fresh cache-busted fetch — and,
 * on a confident match, EDITs the already-sent Telegram message to append a `Link:` line.
 *
 * Entirely best-effort and isolated: it only ever touches its own pending queue and Telegram
 * *edits*, so it can never affect or delay the original forward. `doWork`:
 * 1. drops expired rows, loads the due batch, and re-resolves + edits (or reschedules) each;
 * 2. reschedules itself (a OneTimeWork, since periodic work is min-15-min) while any rows remain;
 * 3. wraps everything so a failure just retries later rather than crashing.
 *
 * `@HiltWorker` — instantiated by the HiltWorkerFactory supplied by TeleForwardApp.
 */
@HiltWorker
class LinkResolveRetryWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val pendingDao: PendingLinkResolutionDao,
    private val linkResolver: LinkResolver,
    private val telegramSender: TelegramSender,
    private val workManager: WorkManager,
    private val notificationConsent: NotificationConsentRepository,
    private val remoteActionKeyboards: RemoteActionKeyboards,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!NotificationAccess.isEnabled(applicationContext) || !notificationConsent.accepted.first()) {
            return@withContext Result.success()
        }

        try {
            pendingDao.deleteExpired(System.currentTimeMillis())
            val due = pendingDao.getDue(System.currentTimeMillis(), BATCH_LIMIT)
            for (row in due) {
                if (!NotificationAccess.isEnabled(applicationContext)) return@withContext Result.success()
                // Per-row isolation: one bad row must not abort the drain of the rest.
                runCatching { processRow(row) }
            }

            // Reschedule ourselves while any rows remain (periodic work is min-15-min, so use a
            // delayed OneTimeWork aimed at the earliest outstanding attempt).
            if (pendingDao.count() > 0) {
                val earliest = pendingDao.getEarliestNextAttempt()
                val delay = if (earliest != null) {
                    (earliest - System.currentTimeMillis()).coerceAtLeast(MIN_RESCHEDULE_MS)
                } else {
                    MIN_RESCHEDULE_MS
                }
                schedule(workManager, delay)
            }
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // Never crash the feature: retry the whole pass later.
            Result.retry()
        }
    }

    /**
     * Re-resolve a single pending row and act on it: on a matched url, edit the sent message to append
     * the link (deleting the row on a done/terminal edit, leaving it on a transient edit failure);
     * on a still-missing match, either give up (attempts/window exhausted) or reschedule with backoff.
     */
    private suspend fun processRow(row: PendingLinkResolutionEntity) {
        val now = System.currentTimeMillis()
        val url = linkResolver.resolveChannelVideo(row.channelId, row.videoTitle).url

        if (url != null) {
            val edit = telegramSender.editAppendLink(
                chatId = row.chatId,
                messageId = row.messageId,
                isCaption = row.isCaption,
                currentText = row.sentText,
                url = url,
                // Telegram strips a message's inline buttons when an edit omits reply_markup, so
                // re-send whatever keyboard this exact message already has (null when it has none).
                replyMarkup = runCatching {
                    remoteActionKeyboards.keyboardForMessage(row.chatId, row.messageId)
                }.getOrNull(),
            )
            when (edit) {
                // Applied (or already applied / gone / unusable): nothing more to do for this row.
                is SendResult.Success,
                is SendResult.Terminal,
                is SendResult.BadRequest,
                -> {
                    pendingDao.deleteById(row.id)
                }

                // The link resolved but the edit couldn't be delivered right now — leave the row and
                // bump its next attempt (without spending a resolve attempt).
                is SendResult.RetryAfter -> {
                    val delay = (edit.seconds * MILLIS_PER_SECOND).coerceAtLeast(MIN_RESCHEDULE_MS)
                    pendingDao.updateSchedule(row.id, row.attemptCount, now + delay)
                }

                is SendResult.Transient -> {
                    pendingDao.updateSchedule(
                        row.id,
                        row.attemptCount,
                        now + backoffMillis(row.attemptCount + 1),
                    )
                }
            }
        } else {
            val decision = decideRetry(row.attemptCount, now, row.expiresAt)
            if (decision.giveUp) {
                pendingDao.deleteById(row.id)
            } else {
                pendingDao.updateSchedule(row.id, row.attemptCount + 1, now + decision.nextDelayMs)
            }
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "magic_link_retry"

        /** First background retry fires ~45s after the missed first attempt. */
        const val FIRST_DELAY_MS = 45_000L

        /**
         * Whole-effort window: a row older than this is abandoned regardless of attempts (~60 min).
         * Widened from 30 min because a high-volume channel where BOTH the `videos.xml` feed AND
         * search results lag still needs to be caught once one source finally catches up.
         */
        const val MAX_WINDOW_MS = 60L * 60L * 1000L

        /** Max resolve attempts before giving up on a row. */
        const val MAX_ATTEMPTS = 7

        private const val MILLIS_PER_SECOND = 1000L

        /** Floor for any self-reschedule delay (WorkManager churn guard). */
        private const val MIN_RESCHEDULE_MS = 30_000L

        /** Max due rows processed per worker run. */
        private const val BATCH_LIMIT = 50

        /**
         * Backoff between resolve attempts, indexed by the upcoming attempt number (1-based): roughly
         * +2m, +5m, +10m, +20m, +30m, +45m. Attempt 0's delay is [FIRST_DELAY_MS] (~45s), applied at
         * insert time. The longer tail (paired with the widened [MAX_WINDOW_MS]) keeps retrying a
         * channel where both the feed and search results lag until one of them catches up.
         */
        private val BACKOFF_MS = longArrayOf(
            FIRST_DELAY_MS, // index 0 — unused at runtime (first delay set on insert)
            2L * 60L * 1000L, // attempt 1
            5L * 60L * 1000L, // attempt 2
            10L * 60L * 1000L, // attempt 3
            20L * 60L * 1000L, // attempt 4
            30L * 60L * 1000L, // attempt 5
            45L * 60L * 1000L, // attempt 6
        )

        /** Delay before the [attempt]-th resolve retry (clamped into the [BACKOFF_MS] table). */
        fun backoffMillis(attempt: Int): Long =
            BACKOFF_MS[attempt.coerceIn(1, BACKOFF_MS.size - 1)]

        /**
         * Pure give-up/backoff decision for a row whose re-resolve still found no match: give up when
         * the next attempt would reach [MAX_ATTEMPTS] or the row has passed [expiresAtMs]; otherwise
         * schedule the next attempt after [backoffMillis]. Extracted for unit testing.
         */
        fun decideRetry(attemptCount: Int, nowMs: Long, expiresAtMs: Long): RetryDecision {
            val nextAttempt = attemptCount + 1
            return if (nextAttempt >= MAX_ATTEMPTS || nowMs > expiresAtMs) {
                RetryDecision(giveUp = true, nextDelayMs = 0L)
            } else {
                RetryDecision(giveUp = false, nextDelayMs = backoffMillis(nextAttempt))
            }
        }

        /**
         * Enqueue (REPLACE) the unique, network-gated retry worker after [initialDelayMs]. Called both
         * to kick off the retry from [DeliveryWorker] and for the worker's own self-reschedule.
         */
        fun schedule(workManager: WorkManager, initialDelayMs: Long) {
            val request = OneTimeWorkRequestBuilder<LinkResolveRetryWorker>()
                .setInitialDelay(initialDelayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            workManager.enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Result of [LinkResolveRetryWorker.decideRetry]: whether to abandon the row, else the next delay. */
data class RetryDecision(val giveUp: Boolean, val nextDelayMs: Long)
