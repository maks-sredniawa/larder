package com.maksforge.larder.tip

import java.time.Duration
import java.time.Instant

/** Finished transfers before the tip is mentioned. */
const val TIP_ASK_AFTER_TRANSFERS = 20

/** How long the app has to have been installed before the tip is mentioned. */
val TIP_ASK_AFTER: Duration = Duration.ofDays(30)

/**
 * Whether the home screen should mention the tip — **once per install, to someone who already uses
 * the app** (ADR-0007).
 *
 * [installedAt] is the package's `firstInstallTime`, which a restore onto a new phone does not carry,
 * so a moved install waits its own month.
 */
fun tipAskDue(
    asked: Boolean,
    transfers: Int,
    installedAt: Instant,
    now: Instant,
): Boolean =
    !asked &&
        transfers >= TIP_ASK_AFTER_TRANSFERS &&
        Duration.between(installedAt, now) >= TIP_ASK_AFTER
