# Architettura, servizi e persistenza

## Un capitolo attraverso il sistema

L'importatore valida un capitolo e lo salva con il suo ordine. Il pianificatore risolve ruolo, versione del profilo e capacità del motore. Se esiste già l'audio compatibile collega l'asset. Per ciò che manca crea lavori persistenti. Un esecutore prende in carico un lavoro e restituisce audio provvisorio. Il telefono valida, codifica e pubblica il file. Podcast e Radio leggono da quel momento lo stesso asset tramite Media3.

Il telefono decide assegnazioni, priorità, versioni e budget. Android e browser possono lavorare su segmenti distinti. La configurazione conserva la destinazione autorizzata per ciascun lavoro. Se il PC si scollega si può riprovare al suo ritorno o scegliere il telefono per una nuova variante locale. Il passaggio al cloud richiede sempre una scelta esplicita sul telefono.

## Organizzazione del futuro codice

Questi sono confini di responsabilità. Iniziare con package all'interno di pochi moduli Gradle e separare un modulo fisico quando serve isolare un SDK nativo, una dipendenza pesante o un componente verificabile da solo. Studio ha una propria build e produce risorse statiche per Android.

| Area proposta | Responsabilità e dipendenze ammesse |
|---|---|
| `app/` | Punto di composizione Kotlin, navigazione Compose Material 3, manifest, registrazione dei servizi, costruzione di repository e adattatori |
| `core-model/`, `core-voice-profile/` | Entità, ID, versioni, ruoli e capacità. Kotlin puro. Un profilo esprime la voce desiderata e la configurazione effettivamente utilizzabile |
| `core-storage/` | Room/SQLite, transazioni, migrazioni, riferimenti ai file privati e DataStore per le preferenze. Implementa i contratti dei repository |
| `core-segmentation/`, `core-generation/` | Regole editoriali, limiti per motore, priorità, acquisizione del lavoro, recupero, budget e contratto di sintesi. Coroutines e Flow per comandi, cancellazione e stato |
| `engine-kokoro/` | Adattatore Android MediaPipe, ciclo di vita della sessione nativa, voci, blocchi e PCM |
| `engine-browser/`, `server-local/` | Sul telefono, capacità del PC, assegnazioni e ricezione risultati. Il server espone Studio e traduce HTTP in casi d'uso condivisi con l'app |
| `web-studio/` | Client TypeScript, Vite, CSS, worker dedicato, inferenza ONNX/WASM. Interagisce con Android solo tramite il protocollo locale |
| `engine-openrouter/`, `security-credentials/` | Catalogo e chiamate HTTPS sul telefono. Il secondo componente custodisce la chiave e ne limita l'accesso all'adattatore |
| `engine-playback/`, `engine-radio/` | Il primo risolve playlist e posizioni e possiede Media3. Il secondo sceglie capitoli e transizioni a partire dai metadati e dalla cronologia |
| `feature-podcast/`, `feature-radio/`, `feature-settings/` | Schermate, ViewModel e stati UI. Nelle impostazioni raggruppare provider, modelli, voci, segmentazione, rete, budget e attività in background |
| `protocol/`, `prompts/` | In implementazione ospiteranno schema v1, specifica HTTP, esempi condivisi e prompt editoriale versionato |

Il dominio definisce i contratti, gli adattatori li implementano, l'app li collega. Una schermata osserva uno stato e invia un comando. Kokoro, HTTP, DAO Room e percorsi fisici dei file rimangono dietro i rispettivi adattatori. Un motore di prova deterministico deve poter esercitare l'intero percorso importazione → ascolto senza pesi né credenziali.

**Contratto vocale.** Un motore dichiara disponibilità, lingue, voci, controlli, limiti di input, formati di uscita e tipo di esecuzione. Riceve testo e configurazione congelata, espone inizializzazione, avanzamento, cancellazione e rilascio, restituisce audio con formato e frequenza o un errore classificato. Il browser realizza questo contratto mediante una presa in carico remota. La pubblicazione definitiva appartiene al telefono.

**Contratto editoriale futuro.** Un generatore di contenuti riceverà fonti, richiesta e schema e produrrà un pacchetto da validare e importare. Nella 0.1 il suo confine coincide con l'importazione manuale. Chi scrive il testo non controlla il provider vocale, la spesa o le credenziali.

## Componenti Android e ciclo di vita

| Componente | Attivazione | Responsabilità, notifica e arresto |
|---|---|---|
| PlaybackService | L'utente preme Play da app o da un controllo multimediale consentito | MediaSessionService con ExoPlayer e tipo mediaPlayback. Gestisce audio focus, disconnessione cuffie, comandi Bluetooth, timer e notifica media. Salva il punto prima di arrestarsi. [Guida Media3](https://developer.android.com/media/media3/session/background-playback) |
| GenerationService | L'utente avvia o riprende la produzione da UI visibile | Foreground service di elaborazione quando applicabile alla versione Android. Una sessione nativa per volta come base. Notifica con completati/totali, pausa, ripresa consentita dal sistema e annulla. Su temperatura elevata, batteria insufficiente o timeout, sospende nuovi incarichi, salva il progresso durevole e rilascia il motore |
| LocalServerService | «Avvia Studio» sul telefono | Gestisce socket sulla LAN selezionata, pagina e associazioni. Mostra IP, codice, PC associati e comando di arresto. Per la sessione con PC valutare il tipo connectedDevice e i suoi prerequisiti reali. Al cambio di rete chiudere la sessione. Se il servizio in background non è ammissibile su un target, esplicitare la modalità in primo piano e trattare Studio a schermo spento come prova aperta. [Tipi di foreground service](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| RecoveryWorker | Rientro nell'app, avvio differito consentito dopo riavvio, manutenzione breve | Con WorkManager riconcilia lease scaduti, file temporanei, asset e coda, in lotti brevi e idempotenti. Espone «Pronto a riprendere» quando l'avvio richiede azione dell'utente |

Con Android 15 e target 35 o superiore, il tempo in background dei servizi di tipo mediaProcessing ha un limite complessivo di sei ore su 24 per app per quel tipo. Il timeout richiede un arresto rapido. Android 16 può imputare i long-running worker alle quote dei job. Decidere in fase di prototipo minSdk, targetSdk, ABI e strategia per le versioni precedenti all'introduzione di mediaProcessing. Provare schermo spento, processo terminato, riavvio e arresto forzato separatamente. Dopo l'arresto forzato riconciliare alla successiva apertura esplicita. [Timeout dei servizi](https://developer.android.com/develop/background-work/services/fgs/timeout) · [Quote WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running)

## Modello persistente

| Dato | Identità e relazioni |
|---|---|
| Episode, Chapter, Segment | ID editoriali stabili. Un episodio ordina i capitoli, ogni capitolo ordina i segmenti. Conservare testo originale, revisione, tag, riassunto e ammissibilità radio |
| Transition | ID, ruolo conduttore, testo e riferimenti opzionali di partenza/destinazione. Anche una transizione può generare un asset |
| Source, ImportBatch | Fonte, episodi/capitoli di riferimento, stato di consultazione, versione del pacchetto, digest ed esito del merge |
| VoiceProfile, ModelPack | Configurazione modificabile con revisioni immutabili, capacità verificate, manifest e versione installata |
| GenerationJob, tentativo | Soggetto e revisione, firma dell'audio richiesto, snapshot, stato, priorità, tentativi, proprietario del lease e scadenza. Conservare solo riferimenti logici alle credenziali |
| AudioAsset | File locale, digest dei byte, firma della ricetta, codec, durata misurata, dimensione e stato. Più segmenti o playlist possono riferirsi allo stesso asset |
| PlaybackPosition, RadioHistory | Episodio, capitolo, segmento e millisecondi locali, oppure sequenza radio, capitolo scelto, motivo, salto e momento dell'ascolto |
| BudgetReservation | Richiesta cloud, periodo, preventivo, importo riservato e costo confermato o incerto. Sopravvive al riavvio |

## Coda e consistenza

1. **Accodamento.** Prima cercare asset pronti e lavori equivalenti. Un vincolo univoco sulla ricetta attiva evita di accodare due produzioni uguali. Congelare testo, profilo, parametri effettivi, revisione e motore. Cambi alle impostazioni valgono per i nuovi lavori. «Rigenera» crea una nuova variante e conserva quella in ascolto.
2. **Priorità.** Prima il prossimo segmento necessario all'ascolto, poi il margine di capitoli già selezionati, poi i lavori manuali e di libreria. Promuovere gradualmente chi attende. Applicare prima i vincoli di ricarica, temperatura, spazio, modello presente, motore autorizzato e budget.
3. **Assegnazione.** Una transazione concede un solo lease temporaneo a un esecutore compatibile, con ID di tentativo e scadenza calcolata dal telefono. Il worker invia heartbeat. Un lease scaduto è recuperabile. Dopo un'interruzione due esecutori potrebbero aver calcolato l'audio, ma solo il tentativo ancora valido può pubblicarlo.
4. **Pubblicazione.** Ricevere o sintetizzare in un temporaneo per tentativo. Decodificare e verificare formato, durata, integrità, spazio e revisione. Preparare il file definitivo tramite rename sullo stesso volume e collegarlo in una transazione che ricontrolla lease e annullamento. Solo l'asset confermato in Room appare nel player. Se cade il processo tra rename e commit, il recupero adotta il file verificabile del tentativo valido o elimina l'orfano.
5. **Esiti.** Da in coda a in lavorazione, validazione, pronto. Per errore transitorio tornare in attesa con ritardo crescente e massimo iniziale proposto di tre tentativi. Per modello incompatibile o input invalido mostrare errore con correzione. Per un addebito incerto sospendere il nuovo invio. La pausa sospende le assegnazioni e conserva i segmenti pronti. L'annullamento invalida i lease interessati. Un upload identico ripetuto dopo la conferma riceve lo stesso esito.

## File e continuità audio

Usare directory private distinte per modelli, asset definitivi e temporanei. WAV PCM16 mono a 24 kHz è il formato di scambio proposto per i due Kokoro. Convertire esplicitamente l'uscita float della pipeline Android. Per il cloud e gli import esterni ispezionare e decodificare il formato effettivo. Sul telefono assemblare i blocchi di un segmento, regolare il livello con protezione dei picchi e codificare una volta in AAC-LC/M4A mono, obiettivo iniziale 64 kb/s da ascoltare in cuffia. Per un audio importato già compatibile preferire il file verificato evitando una seconda compressione. Inserire la pausa editoriale una sola volta e controllare il ritardo/padding dell'encoder al confine tra due asset.

| Durata | Temporaneo PCM16, 24 kHz mono | Archivio a 64 kb/s |
|---|---:|---:|
| 30 minuti | 86,4 MB | 14,4 MB |
| 1 ora | 172,8 MB | 28,8 MB |
| 4 ore | 691,2 MB | 115,2 MB |
| 24 ore | 4,15 GB | 691,2 MB |

Stime decimali, prima di contenitori, indici e modelli. Il picco temporaneo dipende dai segmenti simultanei. Controllare lo spazio prima dell'assegnazione e prima della codifica. Eliminare un file definitivo soltanto quando nessun contenuto, player o lavoro lo riferisce. Tenere testi, credenziali e file personali fuori dai backup remoti automatici del sistema per rispettare l'archivio locale.

La firma di riuso include testo normalizzato, lingua, fonetizzatore, modello e quantizzazione, versione del runtime/pipeline, voce, velocità e ogni istruzione, pausa o trattamento incorporato nel file. Volume del player, timer e dispositivo fisico restano proprietà della sessione. Varianti Android e ONNX possono produrre rese diverse. Distinguere le ricette e riusare sempre l'asset già selezionato quando lo stesso capitolo passa da Podcast a Radio.
