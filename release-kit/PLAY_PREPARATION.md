# FocuSense — dossier preliminare Google Play

Sorgente `99cce9e78963238854e3bbf4fb9c3f6e5e79d6ed`, PDF Checklist App Factory 09/12/2026. **Zero PASS, zero validazione legale, account e Play non verificati.**

## Obblighi specifici
- [ ] RECORD_AUDIO solo livello dBFS dichiarato dal prodotto: provare che nessun campione audio sia conservato/trasmesso, permesso prominente e revoca in sessione.
- [ ] FGS microphone: modalità consentite, uso solo quando sessione attiva e notifica/stop coerenti con policy e restrizioni Android recenti.
- [ ] Google Mobile Ads/UMP (fuori dalla sessione), prodotto focussense_pro_lifetime e assenza Ads con Pro: test su build Play esatta.
- [ ] Dati focus, sensori luce/movimento e score sono inferenze; non presentare diagnosi o garanzie mediche.

## Requisiti ricorrenti
- [ ] Account Play, identità pubblica, trader EU/UK, situazione fiscale, merchant, prezzi, mercati e assistenza reali da titolare/professionista.
- [ ] Release identity: applicationId, versionCode, target API, merged manifest, firmatario, SHA AAB, 16 KB se nativo.
- [ ] Inventariare SDK dati realmente raccolti/condivisi: network, file, sensori, Google SDK, log, backup, identificativi.
- [ ] Privacy Policy specifica su HTTPS + in-app, Data Safety e cancellazione dati/utente, termini e attribuzioni commerciali.
- [ ] Dichiarazioni pubblicità UMP, prodotti Billing, FGS/permessi quando pertinenti, con video se richiesto.
- [ ] Test reali, Play internal/closed dove richiesto, screenshot originali, grafiche 512x512 / 1024x500 e localizzazioni.
- [ ] Tutti gli adempimenti documentati con evidenza; chiusura solo con approvazione esplicita pubblicazione.

Flag provvisori: {"accounts":false,"ads":true,"in_app_purchases":true,"cloud_sync":false,"foreground_service":true,"sensitive_permissions":true}. Le future funzioni non vanno indicate come attive.
