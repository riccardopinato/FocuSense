package com.utilitylab.focussense.monetization

import android.app.Activity
import android.app.Application
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.utilitylab.focussense.BuildConfig
import com.utilitylab.focussense.data.UserPreferences
import com.utilitylab.focussense.data.AppPreferences
import com.utilitylab.focussense.domain.PreferenceSnapshot
import com.utilitylab.focussense.service.SensorStateBus
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

data class MonetizationState(
    val tier: EntitlementTier = EntitlementTier.UNKNOWN,
    val billingReady: Boolean = false,
    val purchaseAllowed: Boolean = false,
    val mayRequestConsent: Boolean = false,
    val persistenceWarning: Boolean = false,
    val productPrice: String? = null,
    val canRequestAds: Boolean = false,
    val adsEnabled: Boolean = false,
    val privacyOptionsRequired: Boolean = false,
    val message: String? = null
) {
    val premium: Boolean get() = tier == EntitlementTier.CACHED_PRO || tier == EntitlementTier.VERIFIED_PRO
    val isVerifiedFree: Boolean get() = tier == EntitlementTier.VERIFIED_FREE
}

class MonetizationManager(
    private val app: Application,
    private val preferences: UserPreferences,
    private val preferenceSnapshot: StateFlow<PreferenceSnapshot<AppPreferences>>
) : PurchasesUpdatedListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val consentInformation: ConsentInformation =
        UserMessagingPlatform.getConsentInformation(app)

    private val _state = MutableStateFlow(MonetizationState())
    val state: StateFlow<MonetizationState> = _state.asStateFlow()

    private var productDetails: ProductDetails? = null
    private val authority = EntitlementAuthority()
    private val cacheWrites = Channel<Boolean>(Channel.CONFLATED)
    private var adsInitialized = false
    private var consentRequestInFlight = false
    private var connecting = false
    private var foregroundSeen = false
    private val configuredAds get() = BuildConfig.USE_TEST_ADS || BuildConfig.ADMOB_PRODUCTION_CONFIGURED
    private fun freeActionNow() = permitsFreeAction(
        authority.tier, preferenceSnapshot.value.currentValue != null,
        billingClient.isReady, authority.checkoutPhase
    )
    fun canRequestAdsNow() = freeActionNow() && SensorStateBus.activeSessionId.value == null && configuredAds && consentInformation.canRequestAds()
    private fun canPurchaseNow() = freeActionNow() && SensorStateBus.activeSessionId.value == null
    private fun canLaunchCheckoutNow(token: Long) =
        authority.canLaunchCheckout(token) && preferenceSnapshot.value.currentValue != null &&
            billingClient.isReady && SensorStateBus.activeSessionId.value == null

    private val billingClient: BillingClient =
        BillingClient.newBuilder(app)
            .setListener(this)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .enableAutoServiceReconnection()
            .build()

    init {
        scope.launch {
            preferenceSnapshot.collect { snapshot ->
                snapshot.currentValue?.let { authority.observeCache(it.premiumCached) }
                refreshAdState()
            }
        }
        scope.launch { SensorStateBus.activeSessionId.collect { refreshAdState() } }
        // Persist authoritative changes serially; a failed write cannot undo Play authority.
        scope.launch {
            for (premium in cacheWrites) {
                try {
                    preferences.setPremiumCached(premium)
                    publishState(_state.value.copy(persistenceWarning = false))
                } catch (_: IOException) {
                    publishState(_state.value.copy(persistenceWarning = true))
                }
            }
        }
        connectBilling()
    }

    fun refreshConsent(activity: Activity) {
        if (!freeActionNow() || SensorStateBus.activeSessionId.value != null || !configuredAds || consentRequestInFlight ||
            activity.isFinishing || activity.isDestroyed) return

        consentRequestInFlight = true
        val params = ConsentRequestParameters.Builder().build()
        consentInformation.requestConsentInfoUpdate(
            activity, params,
            {
                scope.launch {
                    if (freeActionNow() && SensorStateBus.activeSessionId.value == null && !activity.isFinishing && !activity.isDestroyed) {
                        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                            scope.launch {
                                consentRequestInFlight = false
                                refreshAdState()
                            }
                        }
                    } else consentRequestInFlight = false
                    refreshAdState()
                }
            },
            {
                scope.launch {
                    consentRequestInFlight = false
                    refreshAdState()
                }
            }
        )
    }

    fun showPrivacyOptions(activity: Activity) {
        if (!configuredAds || preferenceSnapshot.value.currentValue == null ||
            activity.isFinishing || activity.isDestroyed) return
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            scope.launch { refreshAdState() }
        }
    }

    fun purchasePro(activity: Activity) {
        if (!canPurchaseNow() || activity.isFinishing || activity.isDestroyed) return
        val token = authority.beginCheckout() ?: return
        refreshAdState()
        queryProductDetails { details ->
            // An obsolete product callback cannot launch or reopen checkout.
            if (!authority.isPreparingCheckout(token)) return@queryProductDetails
            if (!canLaunchCheckoutNow(token) || activity.isFinishing || activity.isDestroyed || details == null) {
                recheckBilling(if (details == null) "Prodotto Pro non disponibile su questo account Play." else _state.value.message)
                return@queryProductDetails
            }

            val flowParams = try {
                val paramsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details)
                val offerToken = details.oneTimePurchaseOfferDetailsList?.firstOrNull()?.offerToken
                if (!offerToken.isNullOrBlank()) paramsBuilder.setOfferToken(offerToken)
                BillingFlowParams.newBuilder()
                    .setProductDetailsParamsList(listOf(paramsBuilder.build()))
                    .build()
            } catch (_: IllegalArgumentException) {
                recheckBilling("Impossibile preparare Google Play.")
                return@queryProductDetails
            } catch (_: IllegalStateException) {
                recheckBilling("Impossibile preparare Google Play.")
                return@queryProductDetails
            }

            // Mark IN_FLIGHT and invalidate prior Free BEFORE invoking the SDK.
            // A successful synchronous result is not a purchase completion.
            if (!canLaunchCheckoutNow(token) || !authority.markCheckoutLaunched(token)) {
                recheckBilling()
                return@queryProductDetails
            }
            refreshAdState()
            val result = try {
                billingClient.launchBillingFlow(activity, flowParams)
            } catch (_: IllegalStateException) {
                recheckBilling("Impossibile aprire Google Play.")
                return@queryProductDetails
            } catch (_: IllegalArgumentException) {
                recheckBilling("Impossibile aprire Google Play.")
                return@queryProductDetails
            }
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                recheckBilling(result.debugMessage.ifBlank { "Impossibile aprire Google Play." })
            }
        }
    }

    fun restorePurchases() = recheckBilling()

    fun onForeground() {
        // Initial connection is already started in init. Later visible returns
        // recover a checkout whose callback was lost, and refresh ownership.
        if (!foregroundSeen) {
            foregroundSeen = true
            return
        }
        recheckBilling()
    }

    private fun recheckBilling(message: String? = _state.value.message) {
        authority.reconcileCheckout()
        requestReconciledInventory(message)
    }

    private fun requestReconciledInventory(message: String?) {
        updateState(message = message)
        if (billingClient.isReady) queryOwnedPurchases()
        else connectBilling()
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: MutableList<Purchase>?
    ) {
        val update = purchases.orEmpty().toList()
        scope.launch {
            val owned = ownedPro(update)
            when (authority.onPurchaseCallback(billingResult.responseCode, owned != null)) {
                PurchaseCallbackDecision.AUTHORITATIVE_PRO -> {
                    // Partial positive result is authoritative, never partial absence.
                    val confirmed = checkNotNull(owned)
                    persistAuthority(true)
                    acknowledge(confirmed)
                }
                PurchaseCallbackDecision.RECHECK_CANCELLED -> {
                    requestReconciledInventory(null)
                }
                PurchaseCallbackDecision.RECHECK_UNCERTAIN -> {
                    requestReconciledInventory(billingResult.debugMessage.ifBlank { "Verifica dell'acquisto in corso." })
                }
            }
        }
    }

    private fun connectBilling() {
        if (billingClient.isReady) {
            authority.reconcileCheckout()
            queryOwnedPurchases()
            queryProductDetails()
            return
        }

        if (connecting) return
        connecting = true
        billingClient.startConnection(
            object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    scope.launch {
                        connecting = false
                        val ready = result.responseCode == BillingClient.BillingResponseCode.OK
                        authority.reconcileCheckout()
                        updateState(billingReady = ready)
                        if (ready) {
                            queryOwnedPurchases()
                            queryProductDetails()
                        } else refreshAdState()
                    }
                }

                override fun onBillingServiceDisconnected() {
                    scope.launch {
                        connecting = false
                        // Disconnect is uncertain. Keep a genuine Pro, block
                        // Free actions until reconnect/foreground/restore inventory.
                        authority.invalidateFree()
                        updateState(billingReady = false)
                        refreshAdState()
                    }
                }
            }
        )
    }

    private fun queryOwnedPurchases() {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        val token = authority.beginInventory()
        refreshAdState()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            scope.launch {
                val ok = result.responseCode == BillingClient.BillingResponseCode.OK
                val owned = if (ok) ownedPro(purchases) else null
                val pending = hasConfiguredNonPurchased(purchases, BuildConfig.PRO_PRODUCT_ID, { it.products }, { it.purchaseState })
                // Failed/pending full inventory is not evidence of absence.
                val decision = inventoryDecision(ok, owned != null, pending)
                if (authority.acceptInventory(token, decision) && decision != null) {
                    persistAuthority(decision)
                    owned?.let(::acknowledge)
                } else refreshAdState()
            }
        }
    }

    private fun ownedPro(purchases: List<Purchase>) =
        configuredOwned(purchases, BuildConfig.PRO_PRODUCT_ID, { it.products }, { it.purchaseState })

    private fun acknowledge(owned: Purchase) {
        if (!owned.isAcknowledged) {
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(owned.purchaseToken)
                .build()

            billingClient.acknowledgePurchase(params) { result ->
                scope.launch {
                    if (authority.tier == EntitlementTier.VERIFIED_PRO && result.responseCode != BillingClient.BillingResponseCode.OK) {
                        updateState(message = "Pro attivo; riconoscimento Play da riprovare.")
                    }
                }
            }
        }
    }

    private fun queryProductDetails(
        onResult: ((ProductDetails?) -> Unit)? = null
    ) {
        if (!billingClient.isReady) {
            onResult?.invoke(null)
            return
        }

        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(BuildConfig.PRO_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()

        billingClient.queryProductDetailsAsync(params) { result, detailsResult ->
            scope.launch {
                val details = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    detailsResult.productDetailsList.firstOrNull { it.productId == BuildConfig.PRO_PRODUCT_ID }
                } else null
                productDetails = details
                val price = details?.oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice
                updateState(productPrice = price)
                onResult?.invoke(details)
            }
        }
    }

    private fun persistAuthority(premium: Boolean) {
        updateState(message = null)
        cacheWrites.trySend(premium)
    }

    private fun refreshAdState() = publishState(_state.value)

    private fun publishState(base: MonetizationState) {
        val eligible = freeActionNow()
        val canRequest = canRequestAdsNow()
        val adsEnabled = canRequest

        if (adsEnabled && !adsInitialized) {
            adsInitialized = true
            MobileAds.initialize(app) {}
        }

        _state.value = base.copy(
            tier = authority.tier,
            billingReady = billingClient.isReady,
            purchaseAllowed = canPurchaseNow(),
            mayRequestConsent = eligible && configuredAds,
            canRequestAds = canRequest,
            adsEnabled = adsEnabled,
            privacyOptionsRequired =
                configuredAds && consentInformation.privacyOptionsRequirementStatus ==
                    ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        )
    }

    private fun updateState(
        billingReady: Boolean = _state.value.billingReady,
        productPrice: String? = _state.value.productPrice,
        message: String? = _state.value.message
    ) {
        publishState(_state.value.copy(billingReady = billingReady, productPrice = productPrice, message = message))
    }
}
