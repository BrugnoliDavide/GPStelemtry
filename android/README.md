# GPS Telemetry — App Android + Wear OS

Applicazione nativa Android di **telemetria GPS** con companion app **Wear OS**
(Samsung Galaxy Watch 4 e successivi, Pixel Watch e ogni orologio Wear OS 3+)
per la registrazione della **frequenza cardiaca** durante l'attività.

## Moduli

| Modulo | Contenuto |
|---|---|
| `core` | Libreria Kotlin pura condivisa: modelli, geodesia, **motore di cronometraggio**, GPX, JSON. Compilabile e testata su JVM (`./gradlew :core:test`). |
| `app` | App telefono (minSdk 26): mappe OSM (osmdroid), editor tracciati, cronometro con servizio in foreground, sessioni ed esportazioni. |
| `wear` | App orologio (minSdk 30 / Wear OS 3): dashboard del cronometro che si apre da sola quando parte una sessione sul telefono, battito (Health Services) inviato al telefono via Data Layer, e cronometro senza telefono sui tracciati mandati dal telefono (anche dal riquadro). |

## Funzionalità (app telefono)

- **Tracciati circolari** (partenza = traguardo) e **aperti** (punti distinti).
- **Cancelli a LINEA**: partenza, traguardo e parziali (settori) sono vere
  **linee di cronometraggio** sul terreno — non zone circolari — definite da
  centro, **orientamento (angolo)** e **larghezza**. Alla creazione vengono
  orientate automaticamente perpendicolari al percorso, quando disponibile.
- **Creazione** in due modalità: selezione delle linee sulla mappa +
  percorrenza GPS del percorso, oppure **presa diretta** (partenza = primo
  fix, traguardo = ultimo fix, parziali contrassegnabili al volo; tutte le
  linee perpendicolari alla direzione di moto).
- **Editor dei tracciati** a mappa intera con **vista satellitare**
  predefinita (immagini Esri World Imagery, per vedere bordi della pista,
  cordoli e vie di fuga) e pulsante per passare alla mappa stradale (scura
  nel tema scuro); la scelta è ricordata. Tasto indietro (avvisa se ci sono
  modifiche non salvate). Le linee sono
  disegnate con la loro vera lunghezza e orientamento — a scacchi per
  partenza/traguardo, arancioni per i parziali (P1, P2, …) — e restano
  visibili come linee anche a zoom bassi. Ogni linea si **sposta**
  trascinando il pallino centrale; toccandola si seleziona e si **ruota**
  trascinando la maniglia bianca, oppure con i cursori di **angolo** e
  **larghezza** e il tasto "⟂ Al percorso"; i parziali si rinominano o
  eliminano dallo stesso pannello. Nome, tipo e tolleranza sono in alto.
- **Registrazioni da altri dispositivi**: toccando un tracciato, *Inserisci
  registrazioni da altro device* carica un file GPS registrato con un
  Insta360, uno smartwatch o un ciclocomputer (GPX, TCX, FIT o NMEA, con gli
  orari dei punti) e ne ricava i tempi sul giro, come se fossero stati
  cronometrati dall'app. Prima si verifica tutto: punti abbastanza fitti
  (almeno uno ogni 5 s), niente salti di posizione impossibili e almeno il
  70% della registrazione dentro il corridoio del tracciato; altrimenti un
  errore spiega il motivo. Ogni giro completo diventa una sessione, con la
  frequenza cardiaca se il file la contiene; i giri già inseriti non si
  duplicano.
- **Note vocali** (in azzurro): punti del tracciato con un testo, per
  esempio "frena al cartello dei 100" o "curva cieca a destra", che la voce
  legge quando passi entro 25 m dal punto, una volta per giro. Nell'editor
  si mettono con "+ Nota vocale" e un tocco sulla mappa; toccando la nota la
  si modifica o elimina, tenendola premuta la si sposta. Si spengono da
  Profilo → Voce ("Leggi le note del tracciato"). Viaggiano nel GPX e nei
  tracciati della community, e non contano nel tempo.
- **Neutralizzazioni** (in giallo): settori speciali in cui il tempo non
  scorre (trasferimenti, pit lane…). Nell'editor si creano con
  "+ Neutralizzazione" e due tocchi, ingresso e uscita, e vengono inserite
  nell'ordine di percorrenza; si eliminano a coppie. In corsa, entrando
  nella neutralizzazione il cronometro si ferma e diventa giallo con la
  scritta NEUTRALIZZAZIONE; uscendo riparte. Le uscite dal tracciato al
  loro interno non contano. Nella barra dei settori sono segmenti larghi un
  quarto, gialli una volta attraversati e senza tempo; la durata reale è
  memorizzata nella sessione ma non mostrata né sommata al giro. Viaggiano
  nei GPX (`neutral="true"`) e nell'editor web.
- **Voce al pilota**: a ogni settore e a fine giro una voce femminile
  italiana legge il tempo e il distacco dal record, per non dover guardare
  il telefono (es. "Settore 3, Polledrara, completato in 1 minuto e 13
  secondi. Settore viola! 5 secondi meglio del record."). Annuncia anche
  partenza e neutralizzazioni; i tempi neutralizzati non vengono letti.
  Voce **neurale "Paola"** (Piper, eseguita sul telefono con
  [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)): naturale e senza
  rete durante il giro. Il modello (67 MB) si scarica una volta da
  Profilo → Voce al pilota; finché manca, o in caso di errore, si usa la
  sintesi vocale di Android. L'audio va sul canale delle indicazioni di
  navigazione: passa nell'interfono/auricolari Bluetooth e abbassa la
  musica; funziona anche a schermo spento. La libreria sherpa-onnx (AAR,
  38 MB) è scaricata e verificata (SHA-256) da Gradle alla prima
  compilazione. Prova su dispositivo: `./gradlew :app:connectedDebugAndroidTest`
  (con la voce installata, vedi `PiperDeviceTest`).
- **Tolleranza/margine** per tracciato (5–100 m): semiampiezza del corridoio
  attorno al percorso; tempo e numero di uscite fuori tolleranza sono
  contabilizzati.
- **Cronometraggio automatico**: la telemetria (GPS ~2 Hz, accelerometro
  ~10 Hz, inclinazione pitch/roll, frequenza cardiaca dall'orologio) parte
  all'avvio della sessione; il tempo parte all'**attraversamento della linea
  di partenza** e si arresta su quella del traguardo, con parziali intermedi.
  Il rilevamento è un'intersezione segmento-segmento tra la traiettoria GPS
  e la linea, con istante interpolato: robusto anche ad alta velocità, quando
  i fix sono molto distanziati.
- **Navigazione a schede** (barra in basso): **Cronometra** (tracciati
  personali, editor, cronometro), **Esplora** (tracciati pubblicati dalla
  community: ricerca *vicino a me*, per *nome* o per *pilota*, podio; ogni
  tracciato ha la sua scheda con lunghezza, dislivello, quote, migliori
  settori e giro ideale, e la classifica *Tutti*, per *Categoria* di veicolo
  o solo *Amici*; "Aggiungi ai miei tracciati" per cronometrarsi sulle
  stesse linee) e **Sessioni** (storico dei giri, record in viola).
- **Amici**: lista salvata solo sul telefono (Profilo → *Gestisci amici*,
  oppure tieni premuto un pilota in classifica). Per trovarli basta scrivere
  le prime lettere del nickname: i piloti compaiono mentre scrivi e si
  aggiungono con un tocco. Su ogni tracciato della
  community i loro tempi, la posizione e il distacco dal tuo record
  (pulsante *Amici* in Esplora, azione *Tempi degli amici* nei tuoi tracciati).
- **Profilo** (avatar in alto nella scheda Cronometra): foto profilo,
  **nickname verificato sul server** mentre lo scrivi (con suggerimenti se
  è già preso), profilo pubblico/privato, invio automatico dei risultati,
  tema scuro/chiaro/sistema e spazio per le impostazioni future.
- **Importazione/esportazione dei tracciati in GPX**: esporta dal menu del
  tracciato, importa con il tasto in alto a destra nella scheda Cronometra.
  I GPX esportati dall'app contengono tipo, tolleranza, orientamento e
  larghezza delle linee (estensioni `gpstel`, ignorate dagli altri
  programmi) e si reimportano identici; i GPX generici (traccia o rotta,
  waypoint Start/Partenza e Finish/Traguardo) vengono convertiti con linee
  perpendicolari al percorso, da controllare nell'editor.
- **Tutorial** al primo avvio (rivedibile da Profilo → Aiuto): funzioni
  base, prova del tasto play su un tracciato di prova (non salvato), invito
  a non toccare il telefono durante la guida e **avvertenze d'uso** da
  accettare con "HO CAPITO" (data di accettazione salvata). I permessi
  vengono chiesti dopo il tutorial.
- **Impostazioni** (nel profilo): **unità di misura** metriche (km/h, m,
  km) o imperiali (mph, ft, mi), applicate in tutta l'app; **veicolo
  predefinito** (categoria + modello): quando è impostato, ogni nuova
  sessione viene salvata automaticamente con quel veicolo (modificabile dal
  dettaglio della sessione), altrimenti si usa l'ultimo veicolo usato.
  **Notifiche** scelte per tipo, ognuna con il suo canale di sistema:
  record personale superato («marta_rc ha superato il tuo record»), nuovo
  tracciato in zona (raggio 10/25/50/100 km dall'ultima posizione nota),
  tracciati pubblicati dagli amici, nuovi record degli amici. Il telefono
  controlla le novità circa ogni 15 minuti anche ad app chiusa (WorkManager,
  `POST /users/me/feed`, niente Firebase); toccando la notifica si apre il
  tracciato. Avviso se le notifiche sono bloccate e pulsante «Invia una
  notifica di prova». Predisposte
  (interfaccia e preferenze pronte, attive con il server; contratto in
  `docs/API.md`): classifiche con solo il giro migliore o tutti i giri,
  "Elimina i miei tempi" ed "Elimina profilo" (conferma riscrivendo il
  nickname).
- **Resoconto del giro** (fine giro, dettaglio sessione, immagine):
  dislivello positivo/negativo, velocità massima e media, accelerazione
  massima (g, dal GPS), inclinazione massima (rispetto alla posizione di
  riposo del telefono) e avviso delle uscite dal tracciato.
- **Pubblicazione**: ogni tracciato si pubblica o ritira dal suo menu; i
  giri si pubblicano automaticamente (se attivo) o dall'interruttore nel
  dettaglio sessione, e si possono ritirare.
- **Dettaglio sessione**: tempo e settori colorati, **veicolo** usato
  (testo libero con suggerimenti; l'ultimo usato è proposto per le nuove
  sessioni), pubblicazione in classifica, immagine, esportazioni.
- **Server**: la community gira sul server vero (cartella
  [`server/`](../server/README.md), Raspberry Pi raggiunto con Tailscale
  Funnel). Se il server è occupato o manca la rete l'app attende e
  riprova; i giri non inviati restano in coda e partono appena possibile.
  Nel Profilo l'interruttore **Server di prova** usa invece una community
  simulata sul telefono. Contratto in [`docs/API.md`](docs/API.md).
- **START TRACKING**: la schermata cronometro si apre in attesa; il tasto
  arancione con il simbolo play avvia la registrazione (telemetria + armamento
  della linea di partenza). Dall'elenco, il tasto play di ogni scheda apre
  direttamente il cronometro di quel tracciato.
- **Dashboard orizzontale**: ruotando il telefono (o con il tasto dedicato)
  il cronometro diventa una dashboard a tutto schermo con il **tempo
  gigante** e, sopra, una **barra divisa in settori** (l'intera barra se il
  tracciato non ha parziali). Ogni settore concluso si colora rispetto allo
  storico del tracciato: **viola** = miglior tempo di sempre, **verde** =
  meglio della media, **rosso** = peggio della media; lo stesso vale per il
  tempo finale del giro. Il settore in corso mostra l'avanzamento rispetto
  al suo tempo medio.
- **Stile**: nero vero ad alto contrasto con accento arancione e schede in
  vetro smerigliato (traslucide su uno sfondo con bagliori sfumati). Tema
  **chiaro** già predisposto: si alterna scuro → chiaro → sistema con il
  tasto in alto nell'elenco tracciati (colori in `res/values` e
  `res/values-night`).
- **Schede tracciato**: a sinistra la forma stilizzata del tracciato, al
  centro nome, tipologie e record, a destra il tasto play.
- **Immagine da condividere**: a fine giro (o dalla scheda Sessioni) genera
  un'immagine 1080×1350 con nome del tracciato, traiettoria stilizzata
  colorata per settore, tempo del giro e confronto col record, tempi dei
  settori e telemetria; si condivide con il foglio di Android o si salva in
  PNG.
- **Avviso GPS disattivato**: con la posizione del telefono spenta compare
  una scheda ambra con il mirino GPS barrato (nella schermata principale e nel
  cronometro) e il pulsante **Attiva**, che apre la finestra di sistema per
  accenderla con un tocco; sparisce da sola appena la posizione si riaccende.
  Con il GPS spento START TRACKING non parte e chiede di attivarlo; se si
  spegne durante una sessione lo dice la voce al pilota e lo mostra
  l'orologio (**GPS SPENTO**).
- Registrazione in **servizio foreground** con wake lock: continua a schermo
  spento.
- **Esportazioni**: GPX 1.1 (con `gpxtpx:hr`, `gpxtpx:speed`, `gpxtpx:course`
  nelle estensioni Garmin — formato generico importabile in **Insta360
  Studio**), CSV (GPS / moto / cuore) e JSON integrale.

## Smartwatch Wear OS: dashboard e battito

1. Installare il modulo `wear` sull'orologio (stesso `applicationId` e stessa
   firma dell'app telefono: **requisito del Data Layer**).
2. Aprire l'app sull'orologio una volta: chiede i permessi dei sensori
   (battito) e delle notifiche.
3. Quando parte il cronometro sul telefono, la **dashboard si apre da sola
   sull'orologio** (`RemoteActivityHelper`, indirizzo `gpstelemetry://dashboard`).
   Se il sistema non la porta in primo piano, compare una notifica a tutto
   schermo che la apre con un tocco.

La dashboard è pensata per il quadrante rotondo:

- **anello dei settori** sul bordo, come la barra del telefono: viola record,
  verde sotto la media, rosso sopra, giallo neutralizzazione; il settore in
  corso si riempie rispetto alla sua media;
- **tempo** grande (giallo e fermo nelle neutralizzazioni, nel colore
  dell'esito a fine giro), stato (pronto al via, settore 2 / 3,
  neutralizzazione, fuori pista, nuovo record);
- **distacco dal record** dell'ultimo settore e, all'arrivo, del giro;
- **velocità** (nelle unità scelte sul telefono) e **battito**.
- avviso **GPS SPENTO** se la posizione del telefono si spegne durante la
  sessione.

Il telefono invia lo stato (`/gpstelemetry/live`, JSON di
`core/WatchLink.kt`) circa una volta al secondo e a ogni evento; l'orologio
fa avanzare il cronometro da solo tra un messaggio e l'altro. Con il
telefono irraggiungibile per più di 5 s la dashboard lo segnala. Lo schermo
resta acceso durante la sessione; a fine giro il sensore cardiaco si spegne
dopo un minuto. Si disattiva da Profilo → Smartwatch → **Dashboard
sull'orologio**.

Il battito (1 Hz) arriva al telefono sul percorso `/gpstelemetry/hr`, viene
associato alla sessione in corso e compare nella schermata cronometro e nel
GPX esportato (`<gpxtpx:hr>`). La dashboard lo misura da sola; senza
sessione si può misurare dalla schermata iniziale (**Battito**).

### Cronometro sull'orologio, senza telefono

Da Profilo → Smartwatch → **Tracciati sull'orologio** si mandano
all'orologio i tracciati personali (un interruttore per tracciato). Ogni
tracciato è un elemento del Data Layer (`/gpstelemetry/tracks/<id>`, JSON
di `core/WatchSync.kt` con i record per i colori dei settori): arriva anche
se l'orologio si collega più tardi, e si aggiorna da solo quando il
tracciato cambia o ci sono record nuovi. Con i tracciati va
`/gpstelemetry/config` (account, server, veicolo, unità).

Sull'orologio l'app elenca i tracciati: **AVVIA** fa partire il cronometro
con GPS e battito dell'orologio (`StandaloneService`, stesso `TimingEngine`
del telefono, stessa dashboard con il pulsante STOP, vibrazione a partenza,
parziali e arrivo). Il riquadro (tile) **Cronometro** mostra il tracciato
scelto e un pulsante AVVIA che parte con un tocco ("cambia" per sceglierne
un altro).

A fine giro, due strade in parallelo:
1. l'orologio consegna il giro al telefono (`/gpstelemetry/sessions/<id>`);
   il telefono lo salva tra le sessioni come "… · Orologio" e risponde
   (`/gpstelemetry/session-ack`);
2. sui tracciati in classifica l'orologio lo invia anche direttamente al
   server (Wi-Fi, LTE o rete del telefono), riprovando con WorkManager.

Il telefono invia il giro se l'orologio non l'ha già fatto. Non ci sono
doppioni: il giro ha lo stesso id sui due dispositivi e il server
riconosce lo stesso giro (stesso tempo, istante e categoria) restituendo
lo stesso risultato, senza contarlo due volte né mandare due notifiche.

Nota: su orologi Samsung il sensore è esposto tramite Health Services, lo
stesso usato dall'app; non serve alcuna integrazione Samsung specifica.

## Compilazione

Richiede Android Studio (o SDK Android + JDK 17+):

```bash
cd android
./gradlew :app:assembleDebug     # APK telefono
./gradlew :wear:assembleDebug    # APK orologio
./gradlew :core:test             # test del motore (eseguibili ovunque, senza SDK)
./gradlew :app:testDebugUnitTest # rendering delle schermate su JVM (Robolectric)
./gradlew :wear:testDebugUnitTest # dashboard dell'orologio (quadrante rotondo 454 px)
```

`:app:testDebugUnitTest` disegna le schermate principali (elenco in tema
scuro e chiaro, cronometro verticale/orizzontale, immagine da condividere,
sessioni) con dati di prova e le salva in `app/build/screenshots/`: utile
per controllare l'aspetto senza emulatore. La prima esecuzione scarica il
runtime Android di Robolectric.

In assenza dell'SDK Android (variabile `ANDROID_HOME`/`local.properties`),
il progetto include solo `:core`, così i test di logica restano eseguibili
in qualunque ambiente.

Installazione: `./gradlew :app:installDebug` con il telefono collegato in
debug USB; per l'orologio, debug via Wi-Fi/Bluetooth e
`./gradlew :wear:installDebug`. Le due app devono essere firmate con la
stessa chiave (in debug lo sono automaticamente sulla stessa macchina).

## Permessi richiesti

- Telefono: posizione precisa (GPS), notifiche (Android 13+), servizio in
  foreground di tipo localizzazione.
- Orologio: sensori corporei (frequenza cardiaca), posizione precisa e
  servizio in foreground (cronometro senza telefono), notifiche.

## Importazione in Insta360 Studio

Esportare la sessione in GPX dalla schermata *Sessioni* e importare il file
nella funzione dashboard/dati GPS di Insta360 Studio; i punti contengono i
timestamp UTC reali per l'allineamento con il video.
