package io.github.isatten.doorbellus.data

/** The first doorbell, or an empty one: for tests of single-doorbell settings. */
internal val DoorbellConfig.doorbell: Doorbell get() = doorbells.firstOrNull() ?: Doorbell()
