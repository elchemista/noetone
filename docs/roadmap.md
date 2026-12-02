# Roadmap di sviluppo e criteri di rilascio

La build Android `0.1.0-dev` contiene il primo percorso locale. La checklist descrive i criteri completi per la 0.1, incluse le verifiche sui telefoni fisici e i percorsi Studio e OpenRouter. Le caselle richiedono il risultato complessivo indicato per ciascuna attività. I tempi di sviluppo e il parco dispositivi supportato si stimano con il collaudo della fase 0.

| Fase | Dipende da | Risultato da mostrare |
|---|---|---|
| 0 · Fattibilità | Dispositivo Android, PC e router di prova | Due voci su due esecutori locali, risultati misurati, decisioni su runtime e server |
| 1 · Fondazioni | Contratti concordati. Può procedere con audio campione durante le prove dei motori | Un episodio incrementale e relativi asset identificabili |
| 2 · Produzione | 1 e motore Android verificato | Coda persistente, file pronti per segmento, interruzione e ripresa |
| 3 · Podcast | 1 e primi asset di 2 | Primo percorso completo e utilizzabile sul solo telefono |
| 4 · Studio | 0, 1, 2 | Il PC prende lavoro e restituisce audio anche senza WAN |
| 5 · Cloud facoltativo | Contratti e coda di 1–2 | Un profilo cloud produce un segmento con consenso e contabilità |
| 6 · Radio e notte | 1–3 e raccordi disponibili | Due voci, riuso degli asset, programmazione e timer |
| 7 · Release 0.1 | 3–6 | Matrice dispositivi compilata e dimostrazione di quattro ore |

Il primo percorso completo da consegnare internamente è **testo → Sara sul telefono → segmento salvato → Play da Podcast**. Studio e OpenRouter possono avanzare indipendentemente dopo la stabilizzazione dei contratti. Il prototipo della fase 0 riduce il rischio sul browser prima di investirvi l'intera interfaccia.

## 0 · Verificare la fattibilità

- [ ] **01 · Corpus e ambiente.** Preparare dieci frasi italiane comprendenti accenti, numeri, date, acronimi e nomi propri, un raccordo breve e due segmenti consecutivi con ultima parola riconoscibile. Registrare telefono/SoC, RAM, OS, PC, browser, alimentazione e temperatura di partenza.
- [ ] **02 · Android.** Installare il bundle, provare Sara e Nicola dopo riavvio offline, confrontare i delegate disponibili e riprodurre le due giunzioni. Annotare combinazione SDK/bundle/ABI realmente eseguita.
- [ ] **03 · Browser.** Servire modello e dipendenze dal telefono. In un profilo browser pulito, su HTTP LAN senza Internet, produrre lo stesso testo con entrambe le voci e restituire un WAV valido. Se il wrapper usa il frontend inglese, provare l'adattatore ONNX con fonetizzatore italiano prima di dichiarare supportata la combinazione.
- [ ] **04 · Misure.** Raccogliere avvio a freddo e a caldo, tempo al primo segmento ascoltabile, RAM di picco, spazio occupato, batteria e stato termico in una sessione di almeno 30 minuti. Calcolare il fattore di tempo reale, secondi di elaborazione divisi per secondi audio. Sopra 1× il dispositivo accumula ritardo nell'ascolto progressivo. Valutare buffer iniziale o pre-generazione e misurare separatamente il tempo del trasferimento LAN.
- [ ] **05 · Decisioni tecniche.** Documentare pacchetti e runtime scelti, corpus ascoltato, compatibilità CPU/GPU, minSdk/targetSdk/ABI proposti, tipo e prerequisiti dei servizi, server Linkero o alternativa e browser verificati. Se un percorso fallisce, tracciare il requisito aperto con la prossima prova concreta. Per il core si può proseguire con asset campione.

## 1 · Contenuti e persistenza

- [ ] **06 · Contratti.** Formalizzare schema v1, profili, capacità, contratto audio e prompt abbinato. Conservare casi validi, incompleti, incompatibili e pacchetti fuori ordine.
- [ ] **07 · Dati locali.** Definire indici, chiavi esterne, ordine editoriale e migrazioni Room, preferenze DataStore e directory private. Verificare riapertura di una libreria persistita.
- [ ] **08 · Importazioni.** Consegnare anteprima, merge incrementale, revisione e gestione conflitti per JSON. Importare testo semplice e un audio esterno. Verificare il caso dei dodici invii separati sullo stesso episodio.
- [ ] **09 · Archivio.** Collegare testo e audio con firma di sintesi e digest del file. Due riferimenti allo stesso asset sopravvivono alla rimozione di uno dei due. Un temporaneo troncato resta fuori dalla libreria.

## 2 · Generazione e servizi

- [ ] **10 · Segmentazione.** Configurare parole o caratteri per segmento. Imporre a ogni inferenza il limite proprio del motore. Ricomporre i blocchi e verificare accenti, frasi complete e pause.
- [ ] **11 · Coda.** Congelare le configurazioni, deduplicare e assegnare con transazioni, priorità, lease, heartbeat e limite di tentativi. Due esecutori concorrenti possono pubblicare un solo esito valido.
- [ ] **12 · Sintesi Android.** Collegare motore, servizio e impostazioni. Verificare schermo spento, avanzamento nella notifica, pausa e annullamento, ricarica, batteria, soglia termica e rilascio della memoria.
- [ ] **13 · Finalizzazione.** Validare, normalizzare, codificare AAC/M4A e misurare la durata. Simulare spazio esaurito fra temporaneo e commit. Al ripristino il prossimo tentativo produce un file utilizzabile.
- [ ] **14 · Recupero.** Provare arresto del processo prima e dopo pubblicazione, timeout del servizio, riavvio e ripresa esplicita. Ogni segmento già pronto deve mantenere il suo ID e il relativo file.

## 3 · Podcast

- [ ] **15 · Libreria.** Ricerca, tag, durata, «Continua ad ascoltare», dettagli e navigazione dei capitoli. Un'importazione di quattro ore deve essere navigabile anche con generazione parziale.
- [ ] **16 · Riproduzione di sistema.** Consegnare MediaSessionService, notifica, comandi Bluetooth e blocco schermo. Verificare chiamata/interruzione audio, pausa a scollegamento cuffie e ripresa volontaria.
- [ ] **17 · Ascolto progressivo.** Partire dal primo segmento pronto, aggiungere quelli successivi in ordine, attendere un buco e riprendere dallo stesso punto. Salvare segmento e offset anche al cambio modalità.
- [ ] **18 · Controlli d'ascolto.** Velocità reversibile e timer con dissolvenza su entrambi gli ingressi al player. Collaudare a schermo spento e verificare il volume della sessione seguente.

## 4 · Personal Radio Studio

- [ ] **19 · Server e pairing.** Attivazione da Android, indirizzo, codice temporaneo, scadenza, revoca e cambio rete. Verificare il comportamento con permesso LAN negato e revocato.
- [ ] **20 · Dashboard.** Consegnare UI statica TypeScript/Vite, stato del PC, contatori, import JSON/testo/audio con anteprima e messaggi per sessione scaduta, file errato o memoria piena.
- [ ] **21 · Worker.** Distribuire asset locali versionati, avviare WASM su un thread, negoziare le capacità e completare presa in carico, heartbeat, upload e conferma dal telefono.
- [ ] **22 · Disconnessioni.** Chiudere la scheda, sospendere il PC e interrompere un upload. Verificare scadenza, nuova assegnazione, rifiuto del tentativo vecchio e retry identico dopo una conferma persa.

## 5 · OpenRouter TTS e profili indipendenti

- [ ] **23 · Profili e credenziali.** Configurare ruoli distinti, anteprima locale, gestione chiave e verifica connessione. Rimuovere la chiave e verificare che coda locale e audio archiviato restino utilizzabili.
- [ ] **24 · Catalogo.** Aggiornare modelli, voci, lingue, prezzi e capacità. Nascondere controlli estranei al motore e indicare dati mancanti. Verificare il caso di voce rimossa dal catalogo.
- [ ] **25 · Spesa.** Mostrare preventivo per episodio/ruolo, gestire tetti giornalieri e mensili e modelli gratuiti. Provare due richieste concorrenti sul budget residuo, prezzo ignoto e costo non riconciliato.
- [ ] **26 · Sintesi mista.** Su richiesta approvata, generare via HTTPS un raccordo breve dal telefono, archiviarlo e riascoltarlo offline. Misurare prezzo previsto e disponibile a consuntivo. A rete assente o credito esaurito, i lavori locali continuano. Usare un provider simulato per i casi di guasto.

## 6 · Radio e modalità notte

- [ ] **27 · Programmazione.** Selezionare solo capitoli autonomi pronti, applicare affinità, preferenze e cronologia. Provare libreria vuota, un solo candidato, esaurimento delle novità e fine trasmissione.
- [ ] **28 · Due voci.** Provare collegamento specifico, introduzione alla destinazione, raccordo generico e passaggio diretto. Verificare identità degli asset narrativi tra Podcast e Radio.
- [ ] **29 · Notte.** Provare regolazione del volume, velocità, minor frequenza del conduttore, preferenza per capitoli contemplativi e timer da 15/30/60/120 minuti. Controllare almeno una scadenza reale su dispositivo bloccato.

## 7 · Rilascio

- [ ] **30 · Quattro ore.** Importare un episodio lungo in più pacchetti, generarlo mentre si ascolta e completare le parti mancanti dopo un'interruzione. Verificare ordine, durata e assenza di parole mancanti alle giunzioni. Conservare tempo totale, spazio finale e picco temporaneo.
- [ ] **31 · Autonomia.** Preparare i modelli, togliere la WAN e generare da entrambi i percorsi locali. Spegnere il PC, mettere il telefono in modalità aereo e completare l'ascolto del materiale pronto. Misurare eventuali richieste esterne durante la prova.
- [ ] **32 · Compatibilità e privacy.** Provare la versione Android minima scelta e le soglie Android 15/16/17 pertinenti, un telefono a risorse ridotte e i browser dichiarati. Verificare assenza di contenuti o segreti nei log/backup, scope delle sessioni e assenza di invii cloud nella configurazione locale.
- [ ] **33 · Candidato al rilascio.** Installazione pulita, installazione/import dei pacchetti, aggiornamento conservativo, riproduzione dopo rimozione dei pesi, avvisi di licenza e spazio. Compilare la matrice con esito, versione e limitazioni dimostrate per ogni percorso.

## Come valutare la release

Per ogni prova registrare build, dispositivo e sistema, revisioni di modello/runtime, voce, input e risultato atteso. Per un'anomalia audio annotare asset e secondo preciso. Per un problema di coda annotare ID lavoro, tentativo e stato prima/dopo, mantenendo i testi fuori dai log. Usare lo stesso corpus nelle comparazioni. Almeno un ascoltatore italiano verifica che nessuna frase sia troncata, le voci siano distinguibili e i passaggi tra segmenti non introducano stacchi percepibili.

| Scenario decisivo | Evidenza richiesta |
|---|---|
| Default interamente locale | Primo episodio generato e ascoltato senza una chiave e senza traffico verso Internet dopo l'installazione dei pesi |
| Browser realmente utile | Sessione partita dal vero indirizzo HTTP del telefono con cache fredda, due voci italiane e almeno un asset restituito, confermato e riprodotto |
| Archivio consistente | Reimport e upload duplicati, arresto durante il commit e lease scaduto lasciano una sola versione pubblicata per tentativo valido |
| Cloud sotto controllo | Solo i blocchi deliberatamente assegnati al profilo cloud sono inviati. Preventivo, prenotazione e costo disponibile sono visibili anche dopo riavvio |
| Esperienza d'ascolto | In Podcast ripresa nello stesso segmento entro un secondo dal punto salvato. In Radio il narrato coincide con l'asset del Podcast. A PC spento la playlist locale completa l'ascolto |
| Esecuzione sostenibile | Risultati pubblicati per configurazione su velocità, RAM, spazio e comportamento termico. Dove la sintesi è più lenta dell'ascolto, l'interfaccia comunica il buffer disponibile e permette di pre-generare |

Per ogni configurazione, segnare «Verificata», «Fallita» o «Da provare» e allegare il risultato. Chi cura i motori locali registra gli esiti per lingua e voce. Chi cura Android registra gli esiti per versione e dispositivo. Chi cura OpenRouter registra unità di prezzo, data e capacità del modello usato nella prova.
