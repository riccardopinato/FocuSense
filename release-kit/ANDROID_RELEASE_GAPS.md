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

## Separazione CI / firma commerciale (bozza)

Il run storico [48975274344](https://github.com/riccardopinato/FocuSense/actions/runs/48975274344)
mostra che un push a `main` ha innescato firma permanente e caricamento
dell'archivio Android nel repository pubblico. Non trattare quell'archivio
come privato né come approvazione Play.

- Push a main, PR e dispatch ordinario: test, lint, debug e release **non
  firmata**; durante la build QA non vengono passati gli ID AdMob di
  produzione. L'eventuale artifact QA etichetta chiaramente gli output.
- Firma permanente: solo dispatch esplicitamente autorizzato su main con
  `sign_release=true`; su altra ref il tentativo fallisce. In questa proposta
  nessuna azione produce o carica un pacchetto commerciale sulla PR, e
  neppure il percorso manuale firma/release carica i binari firmati come
  artifact GitHub. Separare in futuro qualsiasi canale di consegna autorizzato.
- La preparazione QA non usa account reali, acquisti, UMP reale, annunci reali,
  cambi di package/chiavi o rimozione dei gate. Il normale checksum e il report
  DEX non provano certificato Play o ruolo della chiave.
- Il repository espone `has_pages=true`. La sorgente Pages non è nota da questa
  prova; **non eseguire il merge** fino a conferma della sorgente e degli effetti
  automatici, anche se la CI Android è verde. La PR Quick Launch #12 è separata.
