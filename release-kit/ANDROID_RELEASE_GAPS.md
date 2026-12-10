# FocuSense — Android release gaps (no certification)

Fonte immutabile `riccardopinato/FocuSense@8ac0b00f480572eea05e2b217b56990697513f6c`, applicationId `com.utilitylab.focussense`. Stato `NOT_STORE_READY` e zero prove fisiche/Play indipendenti.

- [ ] targetSdk=36 e compileSdk=36 dichiarati in app/build.gradle.kts: verificare la versione Android effettivamente distribuita.
- [ ] FOCUSENSE_ADMOB_APP_ID/FOCUSENSE_ADMOB_BANNER_ID sono configurazioni esterne; il fallback usa identificativi test, non dichiarare AdMob production-ready.
- [ ] Foreground service di tipo microphone e permesso RECORD_AUDIO: verificare uso in sessione, stop, revoca e dichiarazioni Play/FGS.
- [ ] Prodotto Play focussense_pro_lifetime: test acquisto, ripristino, pending, refund e revoca; niente Pro certo senza entitlement verificato.
- [ ] Privacy e Data Safety devono coprire misure ambientali e SDK Ads/UMP anche quando non viene conservato audio.

- [ ] Generare **solo dopo approvazione** AAB firmato una volta, con SHA-256, upload certificate, versionCode monotono e package continuity.
- [ ] QA installazione, upgrade conservativo, consent/permission revoke, background, batteria/OEM, operazioni principali su device reali, tracce identificate dall'artifact.
- [ ] Data Safety pubblica, policy app-specific HTTPS e in-app, dichiarazioni FGS/Ads/Billing se applicabili, screenshot/asset da release effettiva.
- [ ] Distribuzione Play e release approval restano azioni del titolare, non sono autorizzate da questa PR.
