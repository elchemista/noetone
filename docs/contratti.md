# Contenuti, importazione e API locali

## Contratto editoriale v1

La specifica seguente è la base per il futuro JSON Schema. L'app Android e Studio devono usare la stessa versione, lo stesso validatore lato telefono e un resoconto leggibile degli errori. Il pacchetto del concept, con `schema_version` uguale a 1 e ID stabili, è il primo esempio da accettare.

| Oggetto | Campi e significato | Regole |
|---|---|---|
| Pacchetto | `schema_version`, `language`, `episode`, `chapters`, con `transitions` e `sources` opzionali | Una versione sconosciuta produce un errore esplicito. Un pacchetto può contenere un solo capitolo di una serie |
| Episodio | `id`, `title`, descrizione, tag, voci suggerite per narratore e conduttore | ID immutabile. Le voci suggerite si risolvono nei profili consentiti sul telefono. Il contenuto importato non può attivare il cloud |
| Capitolo | `id`, `title`, riassunto, tag, `complexity`, `calmness`, `radio_eligible`, `segments` e ordine editoriale | Scale intere 1–5. Per il testo grezzo, chiedere conferma dell’autonomia prima di proporre il capitolo in Radio |
| Segmento | `id`, `order`, `text`, eventuali `speed` e `pause_after_ms` | Testo non vuoto, ordine univoco nel capitolo, velocità positiva, pausa non negativa, valori entro limiti dichiarati. Mostrare gli override in anteprima |
| Transizione | `id`, `from`, `to`, `role`, `text` | Ruolo conduttore. Due estremi per un raccordo, sola destinazione per un'introduzione, entrambi nulli per un raccordo generico |
| Fonte | Identificativo o riferimento, titolo, eventuale URL, capitoli associati, stato di consultazione | Distinguere consultata e indicata ma inaccessibile. Fonti e note stanno fuori dal testo letto |

**Indice prima del copione.** Il pacchetto indice può contenere capitoli con ID, titolo, ordine e lista dei segmenti vuota. Questi record sono bozze. Un pacchetto successivo completa la bozza con gli stessi ID. Il passaggio da bozza vuota a capitolo scritto è un completamento ordinario. La sostituzione di testo già importato segue le regole sulle revisioni. Un capitolo in bozza compare nell’indice e resta in attesa di testo.

**Tre granularità.** Il capitolo ha un senso editoriale autonomo, spesso 5–20 minuti. Il segmento è un'unità di riproduzione, tipicamente 1–2 minuti. Il blocco TTS è la quantità che il singolo motore può sintetizzare con una chiamata. Misurare il limite pertinente dopo normalizzazione, in token fonetici, caratteri o altra unità annunciata dal modello. Spezzare prima su fine frase, poi su una pausa sintattica se una sola frase supera il limite. Conservare tutto il testo e verificare che al ricongiungimento nessuna parola o pausa venga duplicata.

## Importazione incrementale

1. Leggere in staging e validare prima di scrivere. Per JSON verificare schema, ID, riferimenti, ordine e limiti. Per testo semplice l'anteprima propone titolo dal file o prima riga, capitoli da intestazioni o paragrafi e segmenti automatici. Per audio esterno verificare decodificabilità, durata e spazio, quindi associarlo a un capitolo esistente o creare un episodio ascoltabile. Se manca la trascrizione l'audio può comunque essere riprodotto.
2. Confrontare ogni ID e impronta editoriale con la libreria. Stesso ID e contenuto identico è un riuso. Stesso ID con testo o ordine differente richiede scelta esplicita nella schermata conflitti. Proporre «Mantieni versione» o «Importa revisione», mostrando capitoli e audio interessati. Conservare i vecchi file attivi fino al cambio di variante.
3. I pacchetti incrementali aggiungono soltanto i record che contengono. L'assenza di un capitolo non lo elimina. Preferire un indice editoriale con ordine esplicito per pacchetti fuori sequenza. In mancanza di numerazione accodare i capitoli nuovi nell'ordine ricevuto e consentire la correzione in anteprima. I riferimenti a capitoli futuri restano pendenti e non entrano in Radio finché risolti.
4. Confermare in una transazione unica e produrre conteggio di nuovi, identici, revisionati, conflitti e raccordi pendenti. Un errore di validazione lascia la libreria nella versione precedente. Un retry della stessa richiesta restituisce lo stesso risultato. Una correzione della sola descrizione lascia riutilizzabile l'audio. Una modifica del narrato produce una nuova ricetta per i soli segmenti interessati.

**Prova di riferimento.** Importare l'indice «Il mondo degli oloni», poi i capitoli 1 e 3, reinviare il 3 e infine aggiungere il 2. Attesi tre capitoli ordinati, un solo segmento per ciascun ID e il raccordo 1→2 disponibile appena esiste la destinazione. Correggendo una frase del capitolo 2, l'anteprima deve indicare esattamente il segmento da rigenerare.

## Interfaccia di Personal Radio Studio

Il server serve l'interfaccia dalla stessa origine usata dalle API. La pagina iniziale mostra solo l'associazione. Dopo il codice temporaneo, la dashboard mostra connesso/disconnesso, modello, stato di caricamento, lavori in coda, in corso e completati, capitolo corrente, «Importa contenuto», «Importa audio» e «Usa questo computer». Per la prima versione basta il polling con attesa suggerita dal telefono.

| Metodo e percorso proposti | Input essenziale | Esito |
|---|---|---|
| GET `/` | Nessuno | Pagina iniziale e risorse pubbliche minime |
| POST `/api/v1/pair` | Codice mostrato sul telefono e nome del client | Sessione temporanea con permessi per Studio, revocabile |
| GET `/api/v1/status` | Sessione | Stato del server, disponibilità motori, contatori e spazio |
| GET `/api/v1/model-packs/{id}/manifest` e risorse elencate | Sessione e ID noto | File ammessi del pacchetto, versione, dimensioni e digest |
| POST `/api/v1/import` | JSON o testo con tipo dichiarato, anteprima/conferma, identificativo richiesta | Resoconto diff, errori per campo o import confermato |
| POST `/api/v1/audio/import` | File e destinazione scelta | Audio convalidato o motivo del rifiuto |
| GET `/api/v1/episodes` | Sessione, filtri e paginazione | Metadati, capitoli e disponibilità |
| POST `/api/v1/workers/register` | Nome, versione runtime, modello, voci e capacità verificate | Identità dell'esecutore nella sessione |
| POST `/api/v1/jobs/claim` | Worker e capacità | Un segmento, profilo congelato, lease e scadenza, oppure nessun lavoro disponibile |
| POST `/api/v1/jobs/{id}/heartbeat` | Worker, tentativo, lease e progresso | Rinnovo del lease o segnalazione di stop |
| PUT `/api/v1/jobs/{id}/audio` | Identità del tentativo, WAV, metadati e digest | Accettazione dopo verifica o conferma di upload già pubblicato |
| POST `/api/v1/jobs/{id}/fail` | Lease e categoria di errore | Riprogrammazione o sospensione con motivo |
| GET `/api/v1/jobs` | Sessione, filtro e paginazione | Stato coda e avanzamento |

I test di contratto devono verificare 204 quando manca lavoro assegnabile, 401 per sessione scaduta, 403 per operazione fuori dai permessi, 409 per lease obsoleto o revisione in conflitto, 413 per upload troppo grande, 422 per contenuto non valido. Prevedere un limite di streaming indipendente dalla dimensione dichiarata e una segnalazione distinta per spazio insufficiente.

## Confine di fiducia e riuso di Linkero

Il server è spento all'avvio. L'utente lo attiva sulla rete Wi-Fi scelta, legge indirizzo e codice e può revocare ogni sessione. Limitare durata e tentativi del codice, verificare sessione, origine e host atteso sulle richieste, accettare azioni solo dalla dashboard associata e servire percorsi da una lista di asset ammessi. Un worker riceve solo testo e configurazione del lavoro assegnato. Il protocollo HTTP su LAN lascia il traffico leggibile sulla rete, inclusi i contenuti. Mostrare l'indicazione «Usa su una rete fidata» prima di avviare Studio. Su Android 17 con target 37 o superiore richiedere il permesso locale al momento di avviare Studio, gestendo rifiuto e revoca. [Protezione della rete locale Android](https://developer.android.com/privacy-and-security/local-network-permission)

Nella prima fase confrontare il componente esistente di Linkero, se disponibile per revisione, con un piccolo server Android incorporabile, ad esempio NanoHTTPD. Verificare licenza, manutenzione, upload in streaming, file WASM di grandi dimensioni, associazione, binding alla LAN, stop a schermo spento e testabilità. Registrare la decisione con le prove ottenute. Il protocollo applicativo rimane identico con entrambe le alternative.

## Prompt da copiare nelle impostazioni

> Prepara per la mia radio personale un episodio in italiano su [argomento], destinato a [pubblico]. Usa le fonti alle quali hai effettivamente accesso. Spiega i concetti con esempi e connessioni fra discipline. Distingui nel racconto fatti verificati, interpretazioni e ipotesi. Elenca nei metadati le fonti consultate e quelle inaccessibili.
>
> Restituisci un pacchetto JSON valido conforme allo schema v1 allegato dall'app. Per un progetto lungo prepara prima l'indice ordinato con gli ID stabili. Nelle risposte successive mantieni episodio, ID e ordine, e aggiungi soltanto i nuovi capitoli o le revisioni richieste.
>
> Dai a ogni capitolo titolo, ID, riassunto, tag, complessità e tranquillità da 1 a 5. Segna come idonei alla Radio soltanto i capitoli comprensibili da soli. Dividi il narrato di Sara in segmenti ordinati da circa uno o due minuti. Concludi le frasi e mantieni continuità fra segmenti. Tieni URL, bibliografia, codice e indicazioni di regia nei metadati.
>
> Scrivi a parte i brevi interventi di Nicola, indicando i capitoli collegati. Le sue domande introducono un argomento o lo collegano al precedente. Evita saluti ricorrenti. Per [modalità notte] usa uno stile pacato e contemplativo e privilegia immagini e spiegazioni che facilitino un ascolto tranquillo.

La funzione «Copia prompt e schema» dovrà allegare la versione dello schema effettivamente accettata dall'app. La prima importazione del pacchetto prodotto da un autore esterno fa parte del collaudo.
