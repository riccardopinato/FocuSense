package com.utilitylab.focussense.monetization

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.Purchase

/** A partial SDK callback can establish configured ownership, never absence. */
internal enum class PurchaseCallbackDecision { AUTHORITATIVE_PRO, RECHECK_CANCELLED, RECHECK_UNCERTAIN }

internal fun purchaseCallbackDecision(responseCode: Int, hasConfiguredOwned: Boolean): PurchaseCallbackDecision =
    when {
        responseCode == BillingClient.BillingResponseCode.OK && hasConfiguredOwned ->
            PurchaseCallbackDecision.AUTHORITATIVE_PRO
        responseCode == BillingClient.BillingResponseCode.USER_CANCELED ->
            PurchaseCallbackDecision.RECHECK_CANCELLED
        else -> PurchaseCallbackDecision.RECHECK_UNCERTAIN
    }


/** The manager uses this reducer boundary before publishing any callback state. */
internal fun EntitlementAuthority.onPurchaseCallback(
    responseCode: Int, hasConfiguredOwned: Boolean
): PurchaseCallbackDecision {
    val decision = purchaseCallbackDecision(responseCode, hasConfiguredOwned)
    when (decision) {
        PurchaseCallbackDecision.AUTHORITATIVE_PRO -> positiveUpdate()
        PurchaseCallbackDecision.RECHECK_CANCELLED, PurchaseCallbackDecision.RECHECK_UNCERTAIN -> reconcileCheckout()
    }
    return decision
}


/** Generic adapter lets fixtures exercise the exact SDK item classification. */
internal fun <T> configuredOwned(
    items: List<T>, productId: String, products: (T) -> List<String>, state: (T) -> Int
): T? = items.firstOrNull { productId in products(it) && state(it) == Purchase.PurchaseState.PURCHASED }

internal fun <T> hasConfiguredNonPurchased(
    items: List<T>, productId: String, products: (T) -> List<String>, state: (T) -> Int
): Boolean = items.any { productId in products(it) && state(it) != Purchase.PurchaseState.PURCHASED }
