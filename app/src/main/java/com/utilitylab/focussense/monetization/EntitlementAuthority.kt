package com.utilitylab.focussense.monetization

enum class EntitlementTier { UNKNOWN, CACHED_PRO, VERIFIED_PRO, VERIFIED_FREE }
internal enum class CheckoutPhase { IDLE, PRODUCT_DETAILS, IN_FLIGHT, RECONCILING }

/** Main-thread reducer. Only positive ownership or a fresh full inventory is authoritative. */
internal class EntitlementAuthority {
    private var cachedPro = false
    private var verified: Boolean? = null
    private var freeCurrent = false
    private var generation = 0L
    private var checkoutGeneration = 0L
    var checkoutPhase: CheckoutPhase = CheckoutPhase.IDLE
        private set

    val tier: EntitlementTier get() = when {
        verified == true -> EntitlementTier.VERIFIED_PRO
        verified == false && freeCurrent -> EntitlementTier.VERIFIED_FREE
        verified == null && cachedPro -> EntitlementTier.CACHED_PRO
        else -> EntitlementTier.UNKNOWN
    }

    fun observeCache(value: Boolean) {
        if (value) cachedPro = true
    }

    /** Product-details lookup itself suspends ads/consent/new checkout. */
    fun beginCheckout(): Long? {
        if (checkoutPhase != CheckoutPhase.IDLE || tier != EntitlementTier.VERIFIED_FREE) return null
        checkoutPhase = CheckoutPhase.PRODUCT_DETAILS
        return ++checkoutGeneration
    }

    fun isPreparingCheckout(token: Long) =
        checkoutPhase == CheckoutPhase.PRODUCT_DETAILS && checkoutGeneration == token

    fun canLaunchCheckout(token: Long) =
        isPreparingCheckout(token) && tier == EntitlementTier.VERIFIED_FREE

    fun markCheckoutLaunched(token: Long): Boolean {
        if (!canLaunchCheckout(token)) return false
        checkoutPhase = CheckoutPhase.IN_FLIGHT
        invalidateFree()
        return true
    }

    /** Any uncertain callback/failed launch/recovery requires new full inventory. */
    fun reconcileCheckout() {
        ++checkoutGeneration
        checkoutPhase = CheckoutPhase.RECONCILING
        invalidateFree()
    }

    fun beginInventory(): Long {
        freeCurrent = false
        return ++generation
    }

    /** Null is an indeterminate inventory, not evidence of absence. */
    fun acceptInventory(token: Long, owned: Boolean?): Boolean {
        if (token != generation) return false
        ++generation
        // An unrelated inventory must never release an open checkout. Explicit
        // callback/foreground/restore reconciliation changes the phase first.
        if (checkoutPhase == CheckoutPhase.IN_FLIGHT || checkoutPhase == CheckoutPhase.PRODUCT_DETAILS) return false
        if (owned == null) {
            freeCurrent = false
            return false
        }
        verified = owned
        freeCurrent = !owned
        checkoutPhase = CheckoutPhase.IDLE
        return true
    }

    fun positiveUpdate() {
        ++generation // An older full query cannot downgrade a newer purchase.
        verified = true
        freeCurrent = false
        ++checkoutGeneration
        checkoutPhase = CheckoutPhase.IDLE
    }

    fun invalidateFree() {
        ++generation
        freeCurrent = false
    }
}

internal fun permitsFreeAction(tier: EntitlementTier, preferencesCurrent: Boolean,
                               billingReady: Boolean, checkout: CheckoutPhase) =
    tier == EntitlementTier.VERIFIED_FREE && preferencesCurrent && billingReady && checkout == CheckoutPhase.IDLE

// A failed or pending full inventory is indeterminate. A configured owned item wins.
internal fun inventoryDecision(ok: Boolean, hasOwned: Boolean, hasPending: Boolean): Boolean? =
    when {
        !ok -> null
        hasOwned -> true
        hasPending -> null
        else -> false
    }
