# Personal Radio

**Prima build Android di sviluppo · 0.1.0-dev**

Personal Radio trasforma un testo preparato con ChatGPT, Claude o un altro autore in un podcast a capitoli. Gli stessi capitoli alimentano una stazione personale in cui Nicola introduce gli argomenti e Sara li racconta. Il telefono conserva testi, audio, coda e posizione di ascolto. Dopo la preparazione dei modelli, può produrre e riprodurre episodi anche in modalità aereo.

## Avvio rapido

1. Apri il progetto in Android Studio con JDK 17 e Android SDK 35. Da terminale usa `./gradlew :app:assembleDebug` e installa `app/build/outputs/apk/debug/app-debug.apk` su Android 10 o successivo.
2. Nelle **Impostazioni audio**, scarica il pacchetto da 295 MB oppure importa il file `kokoro_int8_fp16.litertlm` corrispondente alla revisione indicata nella guida. Dopo la verifica puoi usare il modello offline. [Bundle di riferimento](https://huggingface.co/litert-community/Kokoro-82M/blob/bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_fp16.litertlm)
3. Premi **Importa contenuto** e incolla un testo o seleziona un file JSON, testo o audio. Per provare Radio con due voci, copia il [pacchetto italiano di esempio](protocol/examples/italiano.json) sul telefono e importalo.
4. Nell'episodio premi **Genera audio**. Appena il primo segmento è pronto puoi ascoltarlo da Podcast. In Radio compaiono i capitoli autonomi con tutti i segmenti pronti. I raccordi di Nicola, quando pronti, vengono riprodotti fra i capitoli.

La build include importazioni incrementali, archivio Room, generazione locale in background, player Media3 e un direttore radio che sceglie capitoli pronti e raccordi presenti. La cronologia usata dal direttore è per sessione. Studio LAN, generazione via browser, OpenRouter e il collaudo di quattro ore restano nella roadmap.

Su emulatore Android 15 x86_64 abbiamo installato Kokoro da file, generato un M4A a schermo spento senza rete e riprodotto il risultato. Una prova Radio ha riprodotto il raccordo di Nicola seguito dall'asset di Sara riutilizzato da Podcast. I test Room si avviano con `./gradlew :app:connectedDebugAndroidTest`. Le prestazioni su un telefono fisico devono ancora essere misurate.

## Come usare il piano

| Documento | Decisione che permette di prendere |
|---|---|
| [Prodotto ed esperienza di ascolto](docs/prodotto.md) | Cosa entra nella 0.1, cosa vede chi ascolta, come si costruisce la programmazione |
| [Architettura e servizi](docs/architettura.md) | Dove collocare il codice, chi possiede ogni dato, chi avvia e recupera il lavoro |
| [Motori vocali e distribuzione dei modelli](docs/motori-vocali.md) | Quali artefatti preparare e come portarli dalla prima installazione alla prima frase, su Android, nel browser e via OpenRouter |
| [Contenuti, importazione e API locali](docs/contratti.md) | Come collaborano autori, Studio e telefono, quali dati accettare e come gestire ripetizioni o conflitti |
| [Roadmap e collaudo](docs/roadmap.md) | In quale ordine sviluppare, quali prove raccogliere e quando considerare pronta la release |

## Decisioni di prodotto

- **Due destinazioni principali.** Radio per l'ascolto continuo, Podcast per scegliere e riprendere un episodio. Importazione, Studio, coda e impostazioni restano raggiungibili dal menu.
- **Un archivio sul telefono.** Ogni capitolo pronto è riproducibile anche a computer spento. Un browser associato può offrire temporaneamente la CPU del PC.
- **Tre percorsi di sintesi nella 0.1.** Kokoro Android è il predefinito. Kokoro su PC usa WASM. OpenRouter TTS è facoltativo, con chiave personale e spesa esplicita. Il percorso interamente locale ha costo API zero.
- **Due lavori distinti.** Nella 0.1 una persona importa i testi. La coda automatizza soltanto la produzione dell'audio. La futura generazione dei testi confluirà nella stessa importazione.
- **Il contenuto dura quanto serve.** La durata di un episodio dipende dalla struttura editoriale e dallo spazio disponibile. Ogni segmento si genera, si conserva e si recupera individualmente.

La prima implementazione usa un modulo Gradle con package distinti per persistenza, sintesi, riproduzione e UI. I passaggi alla distribuzione e alla verifica su dispositivi fisici sono descritti nella roadmap.
