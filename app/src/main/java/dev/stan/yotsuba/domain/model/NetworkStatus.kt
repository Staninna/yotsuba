package dev.stan.yotsuba.domain.model

enum class NetworkStatus {
    Offline, Metered, Unmetered;

    /** True on a connection the carrier bills by the byte; false offline or on wifi. */
    val isMetered: Boolean get() = this == Metered
}
