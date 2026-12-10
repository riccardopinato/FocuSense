# FocuSense — Data Safety source matrix (NOT APPROVED)

`SOURCE_ONLY_DATA_FLOW_INVENTORY`; `riccardopinato/FocuSense@8ac0b00f480572eea05e2b217b56990697513f6c`. NON è un modulo Google Data Safety, una privacy policy pubblica o una prova osservata del traffico della build firmata.

| Flusso o superficie | Fatto da sorgente / prova mancante |
|---|---|
| 1 | RECORD_AUDIO e sensore microfono: l'app dichiara di calcolare soltanto il livello numerico dBFS; verificare che nessuna registrazione o campione sia conservato/trasmesso. |
| 2 | Sensori di luce e movimento e valutazione focus: inventario Room/DataStore, intervalli di conservazione, esportazioni ed eventuale backup Android. |
| 3 | Google Mobile Ads/UMP e Google Play Billing: verificare identificativi, raccolta dati SDK, consenso e prodotto one-time sulla build finale. |
| 4 | Credential Manager e Google ID tra le dipendenze: verificare se e quando sia attivo un profilo/account rispetto al flag preliminare accounts=false. |

Fonti: `README.md`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/utilitylab/focussense/sensors/AmbientAudioMonitor.kt`.

- [ ] Merged manifest, dipendenze transitive, effettivi flussi rete, retention, identificativi, consent e SDK sulla stessa release AAB con SHA.
- [ ] Policy HTTPS pubblicata e coerente con dichiarazioni, link in-app, revoca consensi, cancellazione e gestione backup.
- [ ] Owner/legale verificano la veridicità di ogni risposta Play; nessuna affermazione di zero raccolta dati è certificata.
