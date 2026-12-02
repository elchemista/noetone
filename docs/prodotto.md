# Prodotto ed esperienza di ascolto

## Dal primo testo al primo ascolto

Al primo avvio, «Importa contenuto» accetta un pacchetto JSON, un testo incollato o un file di testo, oppure un audio già disponibile. L'anteprima mostra titolo, ordine dei capitoli, lingua, ruoli e contenuti già presenti. Un file audio può essere ascoltato subito. Per il testo, l'utente sceglie «Genera con Sara». Se manca il pacchetto Kokoro, vede la dimensione, lo spazio richiesto e le opzioni per scaricarlo o importarlo. Dopo il primo segmento pronto compare «Ascolta dall'inizio». Per i successivi la produzione continua in coda.

| Destinazione | Contenuto e azioni principali | Quando manca qualcosa |
|---|---|---|
| Radio | Titolo del capitolo, argomento, indicazione «Conduttore · Nicola» o «Narratrice · Sara», riproduci/pausa, prossimo capitolo, notte | A libreria vuota, «Importa contenuto». Se mancano capitoli autonomi pronti, mostra quelli generabili |
| Podcast | «Continua ad ascoltare» con minuti residui, libreria filtrabile per categorie e tag, ricerca per titolo e argomento, durata e avanzamento | Distingue la durata stimata dal tempo misurato e mostra quanti segmenti consecutivi sono ascoltabili |
| Episodio, da Podcast | Capitoli in ordine, stato per capitolo, ripresa, salti di capitolo, velocità del player e timer | Al primo buco la riproduzione attende con posizione conservata. Si può scegliere un altro capitolo pronto |
| Menu secondario | Importa, coda con motivi di attesa, Studio LAN, impostazioni audio, prompt da copiare, spazio utilizzato | Ogni attesa indica l'azione pertinente, come collegare il caricatore, liberare spazio o riaprire Studio |

Il tap su Radio o Podcast cambia la vista. Una nuova sessione di ascolto parte su azione esplicita. Un solo player gestisce audio focus, cuffie, Bluetooth, notifica e blocco schermo. Il cambio di modalità conserva sia il segnalibro dell'episodio sia il percorso radio. I comandi multimediali annunciano il capitolo corrente. Le etichette per TalkBack descrivono ruolo e azione, e gli stati di generazione restano leggibili anche senza colori.

## Radio Director

1. Considerare i capitoli marcati autonomi e interamente disponibili in locale nella versione audio scelta. Applicare le esclusioni dell'utente, tenere da parte il capitolo corrente e quelli della finestra di ripetizione.
2. Fra i candidati, favorire argomenti condivisi con l'ultimo capitolo, preferenze espresse e materiale nuovo. A parità privilegiare il meno recente, poi l'ID stabile. La modalità notte aumenta il peso della tranquillità e favorisce una complessità compatibile. Salvare la scelta e i motivi per poter riprodurre il comportamento nei test.
3. Cercare una transizione pronta dal capitolo appena terminato al successivo. In alternativa usare un'introduzione specifica per la destinazione, poi un'introduzione generica pronta. In assenza di un raccordo, far partire direttamente il capitolo. Gli interventi avvengono al confine editoriale.
4. Accodare i segmenti narrati puntando agli stessi identificativi audio del podcast. Registrare un ascolto effettivo separatamente da un salto. Quando si esauriscono le novità, applicare la scelta «Riproponi i meno recenti» oppure «Termina». Con un solo capitolo, proporre l'eventuale ripetizione a fine capitolo secondo la stessa scelta.

**Esempio da collaudare.** Sara conclude «Come apprende una rete». Il direttore trova «La natura degli oloni», affine per tag e ancora inedito. Nicola pronuncia il collegamento importato, poi inizia la traccia di Sara già presente in Podcast. Il contatore delle sintesi dei capitoli resta uguale.

## Notte e profili

La modalità notte vale in entrambe le destinazioni. Riduce la velocità del player, applica una regolazione uniforme del volume e offre timer da 15, 30, 60 o 120 minuti con dissolvenza finale. In Radio privilegia i capitoli contemplativi e dirada i raccordi. In Podcast conserva l'ordine editoriale. Timer e dissolvenza appartengono alla sessione multimediale anche a schermo spento. Allo scadere, salvare la posizione e ripristinare il volume normale per la prossima sessione.

| Impostazione | Scelta per il primo utilizzo | Comportamento |
|---|---|---|
| Narratore e conduttore | Sara per i capitoli, Nicola per i raccordi | Ogni ruolo può scegliere un proprio motore, modello, voce e lingua. Si può usare Sara sul telefono e affidare a OpenRouter solo i raccordi |
| Direzione vocale | Naturale, contemplativa, documentaristica o conversazionale | Tradurre il preset esclusivamente nei controlli dichiarati dal motore. Istruzioni libere, tono ed espressività compaiono ove supportati |
| Velocità, volume, pause | Anteprima per profilo, con testo italiano breve | La velocità di sintesi entra nella versione audio. Velocità e volume di ascolto sono reversibili durante il playback |
| Segmentazione | Proposta iniziale di 160 parole e pausa editoriale di 400 ms, regolabili | Mostrare minuti stimati, obiettivo per parole o caratteri e suddivisione tecnica automatica. A 120 parole/min, 160 parole valgono 1 min 20 s a 1×, circa 1 min 24 s a 0,95×, più le pause |
| Risorse | Stato modelli, pacchetti e spazio, opzione «Solo in carica» | Mostrare causa della sospensione e mantenere disponibili i file pronti |
| OpenRouter | Disattivato al primo avvio | Gestione chiave, verifica connessione, aggiornamento catalogo, prezzi, anteprima con costo, filtri gratuiti e tetti giorno/mese |

## Evoluzione

| Versione | Risultato previsto |
|---|---|
| 0.1 | Testi, JSON incrementali e audio importati. Due modalità di ascolto, notte, tre percorsi TTS, generazione persistente, Studio LAN, profili indipendenti e budget |
| 0.2 | Proposta per la scrittura da app via OpenRouter, prompt personalizzati e transizioni dinamiche sottoposte al validatore editoriale |
| 0.3 | Proposta per MCP, accesso dedicato agli agenti e missioni editoriali. Le API locali v1 servono già Studio |
| 0.4 | Proposta per ricerca automatizzata, fonti personali, memoria editoriale e programmazione più evoluta |
| 1.0 | Eventuale sincronizzazione online tra dispositivi su scelta dell'utente |

Per la 0.1 ricerca e scrittura restano agli strumenti dell'autore. Account, abbonamenti, hosting, GitHub, Gmail, database vettoriali e LLM sul telefono restano fuori dal perimetro.
