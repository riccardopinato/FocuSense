# FocuSense — Data Safety source matrix (NOT APPROVED)

`SOURCE_ONLY_DATA_FLOW_INVENTORY`; `riccardopinato/FocuSense@c5a8896d07447b62b9ec13a47bc86e50aa8e68cf` (aggiornamento sorgente, precedente inventario `8ac0b00f480572eea05e2b217b56990697513f6c`). NON è un modulo Google Data Safety, una privacy policy pubblica o una prova osservata del traffico della build firmata.

| Flusso o superficie | Fatto da sorgente / prova mancante |
|---|---|
| 1 | RECORD_AUDIO e sensore microfono: l'app dichiara di calcolare soltanto il livello numerico dBFS; verificare che nessuna registrazione o campione sia conservato/trasmesso. |
| 2 | Sensori di luce e movimento e valutazione focus: Room/DataStore. Il manifest sorgente consente il backup Android; le regole includono database, shared preferences e `datastore/` nel cloud backup e nel trasferimento dispositivo. Verificare dati effettivi, retention, esportazioni, configurazione del candidato e comportamento di ripristino. |
| 3 | Google Mobile Ads 25.5.0, UMP 4.0.0 e Google Play Billing 9.1.0 sono dipendenze dichiarate. Il manager aggiorna il consenso e abilita gli annunci solo con configurazione/test ammesso, `canRequestAds` e assenza di Premium; la connessione Billing e le query acquisti/prodotto one-time sono implementate. Verificare identificativi, raccolta e traffico SDK, consenso e acquisti sulla build finale. |
| 4 | Credential Manager/Google ID: profilo Google opzionale implementato; la risorsa corrente è un placeholder rifiutato dal percorso di login. Se configurato e autorizzato, il percorso salva in DataStore ID derivato da `google.id`, email, nome visualizzato e URI foto. Logout cancella il profilo locale e richiede il clear dello stato credenziale: non dimostra cancellazione remota né rimozione dalle copie di backup. Riconciliare il flag preliminare `accounts=false` prima di ogni dichiarazione. |

Fonti: `README.md`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/utilitylab/focussense/sensors/AmbientAudioMonitor.kt`.

## Evidenza sorgente e decisione ancora aperta (DRAFT)

- `app/build.gradle.kts` (blob `24f48d9540a97dd668fe7b755dd4a5a08a44d86a`) e `app/src/main/java/com/utilitylab/focussense/monetization/MonetizationManager.kt` (blob `2effbd5fd2f971b1c997c147c1344d3fd563208d`): configurazione Ads/UMP/Billing e condizioni del flusso applicativo; non attestano le attività autonome degli SDK.
- `app/src/main/AndroidManifest.xml` (`3f5d474ef56a9b4a9e6c9f357f73ba1e78bacecf`), `app/src/main/res/xml/backup_rules.xml` (`b77e207d76f0666a7c428e28b7c066e9e586ae95`) e `app/src/main/res/xml/data_extraction_rules.xml` (`defbcd580cc79a18921d19d8beda74818dd66333`): backup abilitato, inclusioni esplicite; non è provata la cifratura di ogni record né l'effettiva esecuzione del backup.
- `app/src/main/res/values/strings.xml` (`d607d0907d7264dd1df5176a7eb301f497c23077`), `app/src/main/java/com/utilitylab/focussense/auth/GoogleAccountManager.kt` (`7cbc0d349645af698ec217665b4c6d25e035a70c`), `app/src/main/java/com/utilitylab/focussense/data/UserPreferences.kt` (`874c38a0b3ee530d81407b99b7733f11395d6c27`) e `app/src/main/java/com/utilitylab/focussense/ui/screens/ProfileScreen.kt` (`af897756bde12ef087344d806884ec5b2f90fa1c`): percorso profilo presente, placeholder non operativo nel sorgente, campi persistenti e disconnessione. Le regole di backup includono il percorso DataStore.
- `release-kit/manifest.json` (`e852e292b57252a7088639fd960213df1243c09e`) mantiene `accounts=false`, `account_deletion=NOT_APPLICABLE` e URL null. Questi sono stati preliminari da riconciliare con la configurazione reale del candidato e la qualificazione del profilo/account; NON vengono cambiati o certificati in questa correzione. Verificare cancellazione, eventuale ripristino e trattamento dati SDK prima dell'approvazione. Nessuna policy pubblica o risposta Play viene aggiornata.

- [ ] Merged manifest, dipendenze transitive, effettivi flussi rete, retention, identificativi, consent e SDK sulla stessa release AAB con SHA.
- [ ] Policy HTTPS pubblicata e coerente con dichiarazioni, link in-app, revoca consensi, cancellazione e gestione backup.
- [ ] Owner/legale verificano la veridicità di ogni risposta Play; nessuna affermazione di zero raccolta dati è certificata.
