<div align="center">

# Tameki

貯め木 · "albero dei risparmi"

Un'app Android offline per spese e abbonamenti, che mostra dove puoi risparmiare. Nessun account, nessun server.<br>
Un gestore di abbonamenti e spese gratuito e open source, con promemoria dei rinnovi e senza collegare la banca.

[![Download](https://img.shields.io/endpoint?url=https://antomanc.github.io/stats/badges/tameki.json)](https://antomanc.github.io/stats/)
[![CI](https://github.com/antomanc/tameki/actions/workflows/ci.yml/badge.svg)](https://github.com/antomanc/tameki/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/antomanc/tameki?include_prereleases&label=release)](https://github.com/antomanc/tameki/releases)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](#installazione)
[![Licenza: GPL-3.0](https://img.shields.io/badge/Licenza-GPL--3.0-blue)](LICENSE)

**[Scarica l'APK](https://github.com/antomanc/tameki/releases/latest)** · [Aggiornamenti con Obtainium](#installazione) · [Provala su Google Play](#installazione)

[Installazione](#installazione) · [Funzioni](#funzioni) · [Privacy](#privacy) · [Domande frequenti](#domande-frequenti) · [Compilazione](#compilazione) · [Contribuire](#contribuire) · [English](README.md)

</div>

Tameki tiene spese e abbonamenti in un unico posto, mostra quanto resta da spendere questo mese
e indica gli abbonamenti e le abitudini che conviene tagliare. Tutto gira sul telefono: nessun account,
nessun server, nessuna chiave API. Inglese, italiano, francese, spagnolo, tedesco, portoghese brasiliano, croato e serbo, tema chiaro e scuro.
Software libero sotto GPL-3.0.

<p align="center">
  <img src="fastlane/metadata/android/it-IT/images/phoneScreenshots/1_today.png" width="200" alt="La schermata Oggi in tema chiaro, con il budget rimasto per il mese e le spese recenti">
  <img src="fastlane/metadata/android/it-IT/images/phoneScreenshots/5_quickadd.png" width="200" alt="L'aggiunta rapida con numpad e categoria suggerita">
  <img src="fastlane/metadata/android/it-IT/images/phoneScreenshots/3_recurring.png" width="200" alt="L'elenco abbonamenti ordinato per prossimo addebito">
  <img src="fastlane/metadata/android/it-IT/images/phoneScreenshots/4_save.png" width="200" alt="Le occasioni di risparmio ordinate per importo annuo stimato">
  <img src="fastlane/metadata/android/it-IT/images/phoneScreenshots/6_today_dark.png" width="200" alt="La schermata Oggi in tema scuro">
</p>

## Installazione

Tameki richiede Android 12 o successivo.

**Da GitHub:** scarica l'APK dalla [release più recente](https://github.com/antomanc/tameki/releases/latest)
e aprila. La versione attuale è la 0.3.0. È una build di anteprima. Per ricevere gli aggiornamenti
in automatico puoi aggiungere `https://github.com/antomanc/tameki` a [Obtainium](https://github.com/ImranR98/Obtainium)
(attiva le pre-release finché una release è segnata come pre-release).

- Play Protect può bloccare l'installazione in alcuni Paesi, perché Tameki può chiedere
  in modo facoltativo l'accesso alle notifiche. `adb install` di quell'APK funziona.
- L'APK è firmata con la chiave di upload dello sviluppatore. La build di Google Play è firmata
  in modo diverso, quindi per passare dall'una all'altra bisogna disinstallare prima. Esporta un
  backup da Impostazioni prima di farlo.

**Da Google Play:** Tameki è in test chiuso e non è ancora pubblica. Google richiede 12 tester per
14 giorni. Se vuoi dare una mano, entra nel [gruppo tameki-testers](https://groups.google.com/g/tameki-testers),
poi apri il [link di test](https://play.google.com/apps/testing/dev.antomanc.tameki) e installa.
Le segnalazioni vanno nelle [Issues](https://github.com/antomanc/tameki/issues).

I download di ogni release sono nella [pagina delle statistiche](https://antomanc.github.io/stats/).

## Funzioni

**Spese**
- Aggiunta rapida con numpad e categorie suggerite: importo, un tocco sulla categoria, salva.
- Conti, categorie, note e trasferimenti. Movimenti in più valute con una valuta di base; i cambi
  di riferimento BCE vengono scaricati solo quando servono, e un cambio inserito a mano ha sempre la
  precedenza. Se conosci l'importo addebitato davvero sul conto, i totali usano quello; altrimenti
  la stima di quel giorno.
- Un rimborso si collega alla spesa. Conta nel mese in cui i soldi tornano, e non è trattato come
  una nuova entrata. La riga si legge come rimborso, e la spesa mostra quanto resta.
- Elenco dei movimenti raggruppato per giorno con i totali, ricerca e filtri per periodo, categoria,
  conto, origine e tag. Prima di salvare un pagamento catturato, Tameki cerca un movimento che
  probabilmente ripete e ti lascia confrontarli.
- Confronta un conto con la data di un estratto: il saldo che risulta dai movimenti, quanti sono
  stati contati con una stima, e i 30 giorni che finiscono in quella data.
- Divisioni e tag sono conservati e filtrabili, ma non c'è un editor: arrivano da import CSV,
  automazione o backup. Le sottocategorie non sono ancora esposte nell'interfaccia.

**Abbonamenti e bollette**
- Abbonamenti, bollette ed entrate ricorrenti in un unico elenco ordinato per prossimo addebito, con
  una striscia dei rinnovi a 30 giorni e un totale mensile o annuale per qualsiasi ciclo di
  fatturazione.
- Promemoria prima di un rinnovo e prima della fine di una prova gratuita.
- Storico dei prezzi, un avviso quando il prezzo sale e il prezzo del piano annuale quando lo hai
  inserito.
- Un voto "ne vale la pena?" (ne vale la pena, va bene, poco usato, mai usato). La revisione torna
  dopo 90 giorni, così un piano che hai smesso di usare non va avanti da solo.
- Un piano può essere diviso tra più persone; i totali mensili e annuali usano la tua quota.
- Tameki può suggerire un abbonamento da addebiti mensili ripetuti. Non salva nulla finché non confermi.
- Link per disdire per ogni abbonamento. Aprirlo non cambia nulla; l'app chiede poi se hai disdetto.
  Puoi chiudere il piano, oppure tenere un ultimo addebito in calendario. Registrazione automatica
  facoltativa di ogni addebito.

**Risparmia**
- Occasioni ordinate per importo annuo stimato: abbonamenti non usati o usati poco, servizi che si
  sovrappongono, piani annuali, aumenti di prezzo, prove in procinto di diventare a pagamento, picchi
  di una categoria rispetto alla tua media, piccole spese frequenti proiettate sull'anno.
- Budget con barra del ritmo, obiettivi di risparmio e barre della spesa degli ultimi sei mesi. Una
  serie di giorni senza spese è un incoraggiamento, senza un importo. Le stime sono indicate come
  stime, e un risparmio compare solo quando i dati lo sostengono. Un'occasione può mostrare il
  conto dietro la cifra annua.

**Scontrini**
- Allega uno scontrino a un movimento e leggilo sul dispositivo: Gemini Nano dove il telefono lo
  supporta, altrimenti il riconoscimento del testo di ML Kit, poi un parser euristico. Importo, data,
  esercente e righe arrivano come bozza da correggere prima di salvare. La scansione usa lo scanner
  documenti di Play services e non chiede il permesso della fotocamera; se lo scanner manca, scegli
  una foto.

**AI senza chiavi API**
- L'app parla un formato JSON documentato ([docs/ai-format.md](docs/ai-format.md)). Copia un prompt
  pronto, incolla la risposta del chatbot, guarda l'anteprima di ciò che verrà importato. Condividere
  testo o un'immagine con Tameki funziona allo stesso modo. L'app non invia nulla a un servizio AI.
  I prompt sono in italiano quando la lingua dell'app è l'italiano, e in inglese per ogni altra lingua.

**Automazione e inserimento rapido**
- Deep link `tameki://add?...` e un'azione intent per Tasker, scorciatoie e assistenti. Per
  impostazione predefinita aprono il foglio già compilato; i salvataggi senza conferma restano spenti
  finché non attivi «Consenti salvataggi automatici» in Impostazioni → Automazioni
  ([docs/automation.md](docs/automation.md)).
- Due widget sulla home (aggiunta rapida e riepilogo del mese), un riquadro nelle Impostazioni rapide
  e scorciatoie dell'app.
- Cattura facoltativa delle notifiche di pagamento: legge le notifiche delle app di banca e dei
  portafogli che scegli e le trasforma in bozze da confermare. L'analisi avviene sul telefono; il
  testo delle altre app viene ignorato.

## Privacy

Nessun account, nessuna analitica, nessuna pubblicità. Il database resta nello spazio privato
dell'app.

- La rete serve per i cambi di riferimento BCE (quando usi una valuta diversa da quella di base)
  e per i download dei modelli di Play services: Gemini Nano, riconoscimento del testo e scanner
  documenti. Quelle richieste non includono i tuoi movimenti. Tutto il resto funziona offline.
- Backup e ripristino cifrati con una password che scegli tu, manuali o programmati su una cartella
  che scegli. Importazione CSV con mappatura delle colonne, esportazione CSV e JSON. Il backup
  automatico di Android per questa app è spento.
- Blocco facoltativo con impronta, oppure con il PIN o la sequenza del telefono. Puoi nascondere i
  saldi all'apertura; con loro si nasconde anche lo screenshot dei recenti.

Informativa completa: [privacy policy di Tameki](https://antomanc.github.io/tameki/privacy.html),
linkata anche dentro l'app (Impostazioni → Informazioni).

## Domande frequenti

**Esiste un'app Android gratuita per gli abbonamenti che funzioni offline e senza account?**
Tameki. Abbonamenti, bollette e spese restano sul telefono: niente registrazione, niente server,
niente collegamento alla banca. È software libero (GPL-3.0) e richiede Android 12 o successivo. Non
esiste una versione per iPhone.

**Come capisco quali abbonamenti disdire?**
Dai un giudizio a ogni piano (ne vale la pena, va bene, poco usato, mai usato); la domanda torna dopo 90 giorni.
La scheda Risparmia ordina le occasioni per risparmio annuo stimato: piani poco o mai usati,
servizi che si sovrappongono, piani annuali più convenienti, aumenti di prezzo, prove gratuite in
scadenza e picchi di spesa. Ognuna può mostrare il calcolo dietro la cifra.

**Posso tenere traccia delle spese senza collegare il conto in banca?**
Sì. Aggiungi le spese dal pannello rapido, da un widget, dal riquadro delle Impostazioni rapide o
con un deep link; importa il CSV della banca scegliendo le colonne; scansiona uno scontrino; oppure
lascia che Tameki legga le notifiche di pagamento delle app bancarie che scegli tu. Tutto viene
letto sul telefono e salvato solo dopo la tua conferma.

**ChatGPT, Gemini o Claude possono aggiungere spese?**
Sì, senza chiave API. Tameki ti dà un prompt pronto: incolli la risposta JSON del chatbot e vedi
un'anteprima prima dell'importazione ([formato](docs/ai-format.md)). L'app non invia nulla a servizi
di intelligenza artificiale.

**Mi avvisa prima che finisca una prova gratuita o si rinnovi un abbonamento?**
Sì, con un promemoria prima di ogni rinnovo e prima che una prova diventi a pagamento.

**Posso importare ed esportare i miei dati?**
Importazione CSV, esportazione CSV e JSON, e backup cifrati in una cartella a tua scelta, a mano o
programmati.

**È su Google Play?**
Non ancora in pubblico: è in test chiuso. Installa l'APK dalle release di GitHub, oppure seguilo con
Obtainium.

**C'è una versione per iPhone?**
No. Tameki è solo per Android (Android 12 o successivo).

## Compilazione

Servono JDK 21 e un Android SDK. L'app compila contro la piattaforma 37, ha come target la 36 e
richiede Android 12 (API 31).

```bash
export ANDROID_HOME="$HOME/Android/Sdk"   # oppure imposta sdk.dir in local.properties
scripts/verify.sh
```

`scripts/verify.sh` esegue i controlli di convenzione, i test unitari, lint e le build debug e
release; la CI esegue lo stesso script. Per un ciclo più veloce usa `./gradlew :core:model:test` o
`./gradlew :app:assembleDebug`.

La firma della release legge `TAMEKI_KEYSTORE_PATH`, `TAMEKI_KEYSTORE_PASSWORD`, `TAMEKI_KEY_ALIAS` e
`TAMEKI_KEY_PASSWORD`. Senza queste variabili la build di release ricade sulla chiave di debug e non
va distribuita. Keystore e configurazione locale sono esclusi da Git.

## Architettura

| Modulo | Tipo | Dipende da |
| --- | --- | --- |
| `core:model` | JVM puro | niente: entità, denaro, parser, insight |
| `core:data` | libreria Android | `core:model`: Room, backup, CSV, cambi, impostazioni |
| `core:ui` | Android, Compose | `core:model`: tema e componenti condivisi |
| `scan:api` | JVM puro | `core:model`: contratto del lettore scontrini |
| `scan:mlkit` | libreria Android | `scan:api`, `core:model`: OCR e Gemini Nano |
| `capture` | libreria Android | `core:model`, `core:data`: lettore delle notifiche di pagamento |
| `feature:*` | Android, Compose | `core:model`, `core:data`, `core:ui`, `scan:api` |
| `widget` | Android, Glance | `core:model`, `core:data`, `core:ui` |
| `app` | applicazione | tutto: DI, navigazione, deep link, riquadro |

Le decisioni che meritano un test vivono in `core:model` come funzioni pure. Il tempo arriva da un
`java.time.Clock` iniettato, ogni capacità esterna sta dietro un'interfaccia e le feature non
dipendono l'una dall'altra. I test Roborazzi registrano un PNG per schermata (chiaro, scuro, e font
al 200% dove quella schermata lo ha) in `build/outputs/roborazzi` a ogni esecuzione dei test
unitari. La CI carica quei file e non fallisce se un'immagine cambia. Alcuni test di semantica
fanno fallire la build se una chip o un importo perde l'etichetta che TalkBack deve leggere.

## Contribuire

[Segnala un bug o proponi una funzione](https://github.com/antomanc/tameki/issues). Per i bug includi
versione di Android, dispositivo, versione dell'app e i passi per riprodurre, e rimuovi importi e
altri dati personali da log e screenshot.

Per una modifica sostanziosa, apri prima un'issue per discutere il perimetro. Tieni le pull request
focalizzate e lancia `scripts/verify.sh` prima di considerare il lavoro finito. Le modifiche alla UI
vanno guardate nei nuovi PNG Roborazzi (sono output di build, non file da committare) e controllate
su un dispositivo o emulatore in esecuzione. Le traduzioni vivono in `res/values/strings.xml`
(inglese) e in `values-it`, `values-es`, `values-fr`, `values-de`, `values-pt-rBR`, `values-hr` e `values-sr` di
ciascun modulo. Una stringa nuova serve in tutte e otto.

Altro: [PRODUCT.md](PRODUCT.md) e [DESIGN.md](DESIGN.md) (perimetro e regole di design),
[AGENTS.md](AGENTS.md) (confini dei moduli e convenzioni), [docs/README.md](docs/README.md),
[llms.txt](llms.txt) (un breve riassunto per i modelli linguistici).

## App sorelle

Tameki ha due app sorelle dello stesso autore. Anche loro tengono i dati sul telefono, non chiedono un account e sono sotto GPL-3.0.

- [Ameki](https://github.com/antomanc/ameki): il meteo nella schermata home, con widget, grafici orari e previsioni a dieci giorni.
- [Kateki](https://github.com/antomanc/kateki): un contatore di calorie e macro. Scrivi, detti o fotografi un pasto, e i numeri arrivano dalle tabelle nutrizionali.

## Crediti

- Tipo di carattere: [Hanken Grotesk](https://github.com/marcologous/hanken-grotesk) (OFL), incluso.
- [Ameki](https://github.com/antomanc/ameki), l'app del meteo, è la sorella di design.

## Licenza

GNU General Public License, versione 3. Vedi [LICENSE](LICENSE).
[LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md) aggiunge il permesso necessario per collegare Tameki a
Google Play services, Google ML Kit e alle librerie Jetpack.
