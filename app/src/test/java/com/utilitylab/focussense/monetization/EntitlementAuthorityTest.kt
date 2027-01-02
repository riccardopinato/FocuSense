package com.utilitylab.focussense.monetization

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.Purchase
import org.junit.Assert.*
import org.junit.Test

class EntitlementAuthorityTest {
    @Test fun cachedTrueIsPreservedButFalseDoesNotProveFree() {
        val a = EntitlementAuthority()
        a.observeCache(false)
        assertEquals(EntitlementTier.UNKNOWN, a.tier)
        a.observeCache(true)
        a.observeCache(false)
        assertEquals(EntitlementTier.CACHED_PRO, a.tier)
        a.acceptInventory(a.beginInventory(), null)
        assertEquals(EntitlementTier.CACHED_PRO, a.tier)
        assertTrue(a.acceptInventory(a.beginInventory(), false))
        assertEquals(EntitlementTier.VERIFIED_FREE, a.tier)
        a.observeCache(true)
        assertEquals(EntitlementTier.VERIFIED_FREE, a.tier)
    }

    @Test fun newerPositiveCannotBeDowngradedByOldInventory() {
        val a = EntitlementAuthority()
        val old = a.beginInventory()
        a.positiveUpdate()
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        assertFalse(a.acceptInventory(old, false))
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        a.invalidateFree()
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        assertTrue(a.acceptInventory(a.beginInventory(), false))
        assertEquals(EntitlementTier.VERIFIED_FREE, a.tier)
    }

    @Test fun latestFullInventoryOnlyAndFailedRecheckSuppressesFree() {
        val a = EntitlementAuthority()
        val old = a.beginInventory()
        val latest = a.beginInventory()
        assertFalse(a.acceptInventory(old, false))
        assertTrue(a.acceptInventory(latest, false))
        assertTrue(permitsFreeAction(a.tier, true, true, a.checkoutPhase))
        a.acceptInventory(a.beginInventory(), null)
        assertEquals(EntitlementTier.UNKNOWN, a.tier)
        assertFalse(permitsFreeAction(a.tier, true, true, a.checkoutPhase))
    }

    @Test fun fullInventoryContract() {
        assertNull(inventoryDecision(false, false, false))
        assertNull(inventoryDecision(false, true, false))
        assertNull(inventoryDecision(true, false, true))
        assertEquals(true, inventoryDecision(true, true, true))
        assertEquals(false, inventoryDecision(true, false, false))
    }

    @Test fun allAdAndPurchaseAdmissionsRequireCurrentPreferencesAndVerifiedFree() {
        for (tier in EntitlementTier.entries) for (current in listOf(false, true)) {
            assertEquals(current && tier == EntitlementTier.VERIFIED_FREE, permitsFreeAction(tier, current, true, CheckoutPhase.IDLE))
        }
    }

    @Test fun disconnectedFreeStopsBeingCurrentWithoutRestoringStaleCache() {
        val a = EntitlementAuthority()
        a.observeCache(true)
        a.acceptInventory(a.beginInventory(), false)
        a.invalidateFree()
        assertEquals(EntitlementTier.UNKNOWN, a.tier)
        assertFalse(permitsFreeAction(a.tier, true, true, a.checkoutPhase))
        a.observeCache(true)
        assertEquals(EntitlementTier.UNKNOWN, a.tier)
    }

    private fun freshFree(): EntitlementAuthority = EntitlementAuthority().apply {
        assertTrue(acceptInventory(beginInventory(), false))
    }

    private fun admitted(a: EntitlementAuthority, ready: Boolean = true): Boolean =
        permitsFreeAction(a.tier, true, ready, a.checkoutPhase)

    @Test fun checkoutBlocksAllFreeActionsFromDetailsThroughSuccessfulLaunch() {
        val a = freshFree()
        assertTrue(admitted(a))
        val token = checkNotNull(a.beginCheckout())
        assertFalse(admitted(a))
        assertNull(a.beginCheckout())
        assertTrue(a.canLaunchCheckout(token))
        assertTrue(a.markCheckoutLaunched(token))
        assertEquals(CheckoutPhase.IN_FLIGHT, a.checkoutPhase)
        assertFalse(admitted(a))
        assertNull(a.beginCheckout())
        assertFalse(a.canLaunchCheckout(token))
        val unrelated = a.beginInventory()
        assertFalse(a.acceptInventory(unrelated, false))
        assertEquals(CheckoutPhase.IN_FLIGHT, a.checkoutPhase)
        assertFalse(admitted(a))
    }

    @Test fun incompleteOrErrorCallbackAlwaysRechecksBeforeSecondCheckoutOrBanner() {
        val codes = listOf(
            BillingClient.BillingResponseCode.OK, // empty/irrelevant/pending partial update
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED,
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
            BillingClient.BillingResponseCode.ERROR,
            BillingClient.BillingResponseCode.USER_CANCELED
        )
        for (code in codes) {
            val a = freshFree()
            val token = checkNotNull(a.beginCheckout())
            assertTrue(a.markCheckoutLaunched(token))
            val decision = a.onPurchaseCallback(code, false)
            assertEquals(
                if (code == BillingClient.BillingResponseCode.USER_CANCELED)
                    PurchaseCallbackDecision.RECHECK_CANCELLED
                else PurchaseCallbackDecision.RECHECK_UNCERTAIN,
                decision
            )
            assertEquals(CheckoutPhase.RECONCILING, a.checkoutPhase)
            assertFalse(admitted(a))
            assertNull(a.beginCheckout())
            assertFalse(a.acceptInventory(a.beginInventory(), null))
            assertFalse(admitted(a))
            // A successful full inventory is the only route back to Free.
            assertTrue(a.acceptInventory(a.beginInventory(), false))
            assertTrue(admitted(a))
        }
    }

    @Test fun actualConfiguredItemAdapterDistinguishesEmptyIrrelevantPendingAndOwned() {
        data class Item(val products: List<String>, val state: Int)
        val pro = "pro"; val owned = Item(listOf(pro), Purchase.PurchaseState.PURCHASED)
        val other = Item(listOf("other"), Purchase.PurchaseState.PURCHASED)
        val pending = Item(listOf(pro), Purchase.PurchaseState.PENDING)
        for (items in listOf(emptyList(), listOf(other), listOf(pending))) {
            val result = configuredOwned(items, pro, { it.products }, { it.state })
            assertNull(result)
            assertEquals(PurchaseCallbackDecision.RECHECK_UNCERTAIN,
                purchaseCallbackDecision(BillingClient.BillingResponseCode.OK, result != null))
        }
        assertTrue(hasConfiguredNonPurchased(listOf(other, pending), pro, { it.products }, { it.state }))
        assertFalse(hasConfiguredNonPurchased(listOf(other, owned), pro, { it.products }, { it.state }))
        assertEquals(owned, configuredOwned(listOf(other, pending, owned), pro, { it.products }, { it.state }))
    }

    @Test fun positivePurchaseWinsAndErrorNeverRevokesGenuinePro() {
        val a = freshFree()
        val token = checkNotNull(a.beginCheckout())
        assertTrue(a.markCheckoutLaunched(token))
        val old = a.beginInventory()
        assertEquals(PurchaseCallbackDecision.AUTHORITATIVE_PRO,
            a.onPurchaseCallback(BillingClient.BillingResponseCode.OK, true))
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        assertFalse(a.acceptInventory(old, false))
        a.onPurchaseCallback(BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED, false)
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        assertFalse(a.acceptInventory(a.beginInventory(), null))
        assertEquals(EntitlementTier.VERIFIED_PRO, a.tier)
        assertFalse(admitted(a))
    }

    @Test fun synchronousFailureOrForegroundRecoveryInvalidatesOldProductAndInventory() {
        val a = freshFree()
        val token = checkNotNull(a.beginCheckout())
        assertTrue(a.markCheckoutLaunched(token))
        a.invalidateFree() // disconnection alone does not end the in-flight latch
        assertEquals(CheckoutPhase.IN_FLIGHT, a.checkoutPhase)
        a.reconcileCheckout() // synchronous failure, foreground return, or Restore
        assertFalse(admitted(a))
        val old = a.beginInventory()
        a.reconcileCheckout()
        assertFalse(a.acceptInventory(old, false))
        assertTrue(a.acceptInventory(a.beginInventory(), false))
        val new = checkNotNull(a.beginCheckout())
        assertFalse(a.canLaunchCheckout(token))
        assertTrue(a.canLaunchCheckout(new))
        a.reconcileCheckout() // asynchronous details superseded
        assertFalse(a.canLaunchCheckout(new))
    }

    @Test fun readyAndCheckoutStateArePartOfTheSameFreeActionAdmission() {
        for (tier in EntitlementTier.entries) for (prefs in listOf(false, true))
            for (ready in listOf(false, true)) for (phase in CheckoutPhase.entries) {
                val expected = tier == EntitlementTier.VERIFIED_FREE && prefs && ready && phase == CheckoutPhase.IDLE
                assertEquals(expected, permitsFreeAction(tier, prefs, ready, phase))
            }
        val a = freshFree()
        assertFalse(admitted(a, ready = false))
    }

    @Test fun unsolicitedEmptyCallbackAlsoInvalidatesPriorFreeBeforeInventory() {
        val a = freshFree()
        assertTrue(admitted(a))
        assertEquals(PurchaseCallbackDecision.RECHECK_UNCERTAIN,
            a.onPurchaseCallback(BillingClient.BillingResponseCode.OK, false))
        assertFalse(admitted(a))
        assertEquals(CheckoutPhase.RECONCILING, a.checkoutPhase)
    }
}
