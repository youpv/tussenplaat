# De speler testen

## Resultaat op de uitzending van 19 december

De eerste twee uur dienden voor de afstelling. Daarna volgde de gemiste campagne van 10.57 uur. De derde rij begint om 11:51:08, na het vastleggen van de aangepaste reclameherkenning in `3b4c7ba`. De opnamen rond 12, 13 en 14 uur kwamen pas daarna binnen. Deze indeling geldt voor reclame. De afbakening van de optionele nieuwsfunctie en het programmafilter zijn later nog aangepast.

| Uitzending | Blokken gevonden | Precisie in tijd | Recall in tijd | Verloren presentatie | Doorgelaten reclame |
|---|---:|---:|---:|---:|---:|
| Afstelling, eerste 2 uur | 4/4 | 98,427% | 100% | 0 van 1.319,510 s | 0 van 628,220 s |
| Herhaling met de gemelde spot | 2/2 | 99,417% | 100% | 0 van 956,574 s | 0 van 454,197 s |
| Latere uitzending | 6/6 | 98,780% | 100% | 0 van 5.015,984 s | 0 van 1.211,742 s |
| Samen | 12/12 | 98,808% | 100% | 0 van 7.292,068 s | 0 van 2.294,159 s |

De standaardinstellingen gaven 100% precisie en recall per blok. Er waren geen extra blokken, 0% onterechte skips tijdens gesprekken en 0 s verlies van het NOS Journaal. De gelabelde presentatie omvat ook interviews en sketches voor publiek. De lagere precisie in tijd komt vooral doordat de speler de Ster-stem en het fluitje ook overslaat. De luisterlabels komen van één zaterdag. Nieuwe campagnes zonder herkenbaar geluid blijven een risico.

De opname van 21.230,160 s leverde 22 volledig afgespeelde nummers en twaalf overgangen terug naar radio op. Bij 903.331.776 ongemengde stereosamples was het verschil met de uitzending nul. De speler had geen haperingen en eindigde 49,918 s achter de ingestelde buffer. De aparte afspeelproeven telden 78 gevallen, 311 hele nummers en 98 gecontroleerde overgangen naar radio. Geen nummer werd afgebroken.

De aparte nieuwsstand herkende 99,920% van het gelabelde nieuws. Bij lange aankondigingen over de NOS-muziek verdween ook 25,528 s presentatie. De presentatiestand herkende 87,836% van de gesprekken en liet het volledige nieuws staan. Beide opties staan standaard uit.

Bij 468 keuzes op basis van 39 platen uit de uitzending pasten 458 keuzes bij de genrecombinaties uit de test. De gemiddelde absolute verschillen waren 8,4 jaar, 14,9 bpm en 0,047 op de energieschaal van 0 tot 1. In de Top 2000-proef vielen alle 78 keuzes binnen rock of pop. De verschillen waren 5,6 jaar, 17,1 bpm en 0,113 energie. Bij een proef van twee uur na de laatste plaat van de ochtend koos de speler 64 nummers uit acht passende titels. De zes laatst gespeelde nummers kwamen bij de volgende keuze niet terug.

## De release-APK van versie 0.10.0

Op 24 december is de ondertekende APK geïnstalleerd op een schone emulator met Android 17. Sky Radio speelde live met titel en artiest, het instellingenscherm opende en de app startte opnieuw na een geforceerde stop. Er waren geen crashes. Spotify, Android Auto en speakers zijn met dit bestand niet geprobeerd.

## Haperingen op de speaker en versie 0.9.0

Op 24 december viel de muziek op een Sonos weg terwijl het logboek van de Samsung meeliep. De encoder verwerkt normaal 50 blokken van 20 ms per seconde. Tussen 13:33:40 en 13:34:06 zakte dat in stukken van vijf seconden naar 41, 36 en 21. De vaste controle van de speaker, elke 3,02 s, kwam om 13:33:43 een halve seconde te laat en om 13:33:50 1,3 s. De wifi-sterkte was -40 dBm en de radiostream werd niet verbroken. Radio stuurde het geluid precies op tijd, zonder reserve op de speaker, en vulde elk gat van meer dan 60 ms met stilte.

Versie 0.9.0 blijft 4 seconden voor en haalt na een storing in. De [regressietest](../android/app/src/test/kotlin/nl/youp/radio/RoomRelayTest.kt) houdt het geluid 1,2 s tegen. Met de oude regel voor stilte vielen er 16 gaten in de muziek, met de nieuwe geen. Een dode radioverbinding wordt nu na 4 in plaats van 12 seconden vervangen. De luisterproef op de Sonos met deze versie moet nog.

De webspeler liep op dezelfde dag 12 minuten in Firefox 162 zonder lege buffer, ook tijdens het bouwen van de app.

FLAC en WAV zijn vergeleken met FFmpeg. Bij 48 kHz waren alle samples gelijk, bij 44,1 en 96 kHz was het verschil hoogstens één afrondingsstap. De [muziektest](../core/test/music_test.cpp) controleert een toon van 15 kHz en een 24-bits WAV van 96 kHz.

```sh
make spotify-test
```

Deze proef start het echte programma met een nagebootste Spotify-app op een eigen D-Bus. Hij koppelt met één klik, slaat een nummer over, pauzeert, gaat verder en controleert dat de app 3 seconden voor het einde stopt. Een aanvraag van een andere website wordt geweigerd. Spotifast zelf is nog niet op deze manier beproefd.

## Sky Radio en Radio 10 in versie 0.8.3

Op 20 december slaagden 98 Android-tests en zes afspeelproeven met de Android-koppeling op Linux. Lint vond geen problemen. Na installatie van de gecontroleerde APK meldde de Samsung versie 0.8.3, build 12. De [afspeelproeven](#afstemmen-op-sky-radio-en-radio-10) gebruiken de opgenomen uitzendingen.

In een lokale test op Linux kon de nagebootste ontvanger in 33 van 500 pogingen nog verbinding maken meteen nadat de app de Cast-sessie had gesloten. De app wacht nu tot de server geen verbindingen meer aanneemt. Bij de herhaling lukte geen van de 500 pogingen. Met `make receiver-test` kwamen beide testtonen op het juiste stereokanaal aan. Er was geen nieuwe luisterproef op de fysieke speaker.

## Wat is getest in versie 0.8.1?

De tests van 20 december draaiden op Linux. De APK is gebouwd voor arm64 en x86-64. De handtekening en het zipbestand zijn gecontroleerd. De installatie op de Samsung meldt versie 0.8.1, versiecode 10. De luidsprekerproef was met 0.8.0. De laatste fysieke proef met Android Auto was met 0.4.0.

### Android en Android Auto

Voer dit uit met een gevulde Gradle-cache en de [bouwgereedschappen](handleiding.md#bouwen) uit de handleiding.

```sh
(cd android && ./gradlew --no-daemon --offline -Pandroid.builder.sdkDownload=false :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest)
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --verbose android/app/build/outputs/apk/debug/app-debug.apk
unzip -tq android/app/build/outputs/apk/debug/app-debug.apk
```

Alle 97 tests slaagden en lint vond geen problemen. Het hoofdscherm met een lange titel en volumeregeling paste zonder scrollen op 360 × 640, 393 × 850 en 411 × 840 dp. De proef tekende het hoofdscherm met Robolectric op Android 16 en controleerde de zenderkeuze, de knoppen voor de timer en de luidsprekers en de mogelijkheid om een vaste skip terug te draaien. Bij de timer zijn ook een titelwissel, het annuleren en de laatste vijf seconden van de volumeregeling getest. De [afspeelproeven](../core/test/external_test.cpp) gebruiken de echte mixer en een nagebootste tweede speler.

De [speellijst van 20 december](../android/app/src/test/resources/npo2-airplay.json) bevat 50 platen uit de [live lijst van Radio 2](https://www.nporadio2.nl/api/tracks). Bij 18 stond een Spotify-link. Na uitsluiting van de laatste zes radioplaten bleven 16 verschillende opnamen over, nog vóór toevoeging van de eigen tabel of een wachtrij. De Android-test controleert de keuze en de browser test de rangschikking in WebAssembly.

Met de originele opname op deze computer test je ook de koppeling tussen Kotlin en de C++-speler. De proef bouwt dezelfde JNI-code voor Linux, leest het reclameblok met de gemelde spot en laat de speler zonder wachtrij kiezen. De speelklok van Spotify is gesimuleerd. Er is geen telefoon of Spotify-account nodig.

```sh
make -j5 replay-android
```

De [proef](../android/app/src/replay/kotlin/nl/youp/radio/NativeReplayTest.kt) schakelde bij 46,720 s over. Voor een verwachte 211,387 s koos de speler *New Light* van John Mayer uit de meegeleverde tabel met Spotify-opnamen. Met de gevraagde drie seconden eraf duurde het nummer 214,426 s. Buiten de overgangen bleef de radiomix 212,140 s stil. Het eerste teruggehaalde radiosample lag op 256,750 s in de opname, 63 ms na het einde van de laatste spot. Na **Voortaan overslaan** viel dezelfde opname af bij de volgende keuze.

Alle vijf proeven met Kotlin en de native speler slaagden. Bij de startspot van Sky speelde vanaf het eerste sample vervangmuziek als het filter aanstond. De [overdracht](../android/app/src/replay/kotlin/nl/youp/radio/NativeReplayTest.kt) gebruikte dezelfde mp3 en een nagebootste Spotify-sessie. **Nu casten** gaf één pauzeopdracht. **Na dit nummer** wachtte op het eindbericht. Daarna kwam in beide gevallen lokale muziek uit de mixer, zonder een tweede opdracht om Spotify te starten. Het [dialoogvenster](../android/app/src/test/kotlin/nl/youp/radio/PlayerScreenTest.kt) is ook met beide keuzes en met annuleren getest. De volledige overstap van de Spotify-app naar een fysieke speaker is nog niet beproefd.

De muziekmap kreeg voorrang en het loskoppelen liet de actieve mp3 doorspelen. De mapkiezer is niet op de Samsung bediend. De artiestproef sloot ook gastbijdragen uit. Een cover bleef beschikbaar. De [lijst met bandnamen](../core/src/bands_il.inc) is een selectie uit de [openbare kerngegevens](https://musicbrainz.org/doc/About/Data_License) van MusicBrainz, opgehaald op 20 december. Van de 14.815 artiesten met hoofdgebied IL waren er 1.545 verschillende groepen. De speler gebruikt 1.451 namen, inclusief enkele Engelse namen en Temper City. Korte en dubbelzinnige namen zijn deels weggelaten. De speler krijgt doorgaans geen unieke artiestcode van de zender.

De [sessietest](../android/app/src/test/kotlin/nl/youp/radio/ExternalSessionTest.kt) bootst een Spotify-app na die een directe keuze bevestigt, negeert of te laat beantwoordt. De werkelijke Spotify-versie op de Samsung kan toegang tot zoeken of afspelen op nummer-ID weigeren. Controleer op de telefoon of **Spotify · ontdekt** pas verschijnt als de aangevraagde plaat speelt. **Spotify · wachtrij** betekent dat de keuze uit de wachtrij kwam. Herhaal met een lege wachtrij en controleer of er lokale muziek begint als Spotify de opdracht negeert.

### Windows en Ubuntu via de browser

De proef gebruikt Node.js 22, Playwright met Chromium en axe-core. De opdracht gebruikt de lokaal beschikbare browserpakketten. Geef bij een andere installatie hun map door in `NODE_PATH`.

```sh
export NODE_PATH="${NODE_PATH:-$HOME/.cache/ui-qa/node_modules}"
make web-test
node desktop/tests/browser.cjs --live --timer
node desktop/tests/continuous.cjs 25
make replay-web
```

De acht tests van de webspeler en de bediening in Chromium 159 op Linux slaagden voor het losse bestand en de website. De websitetest laadt de gebouwde bestanden via Playwright. Er is geen site gepubliceerd. De proef bediende onder meer de minispeler, de zenderknoppen, de programmagids, het bewaren en overslaan van platen, de mp3-import en beide soorten slaaptimers. De pagina paste op de geteste breedtes van 320 tot 1.440 pixels. De automatische controles met axe-core vonden in de onderzochte schermen geen overtredingen van de geteste WCAG 2.0- en 2.1-regels op niveau A en AA.

Bij de live proef leverden alle vijf de zenders stereogeluid aan de browser. De uitvoer stond gedempt. Een meter ná de volumeregeling controleerde de samples. De laatste minuutproef stopte na 60,041 s. Windows en Edge zijn niet apart getest.

Van 01:46 tot 02:11 op 20 december speelden Radio 2 en Radio 10 tegelijk in twee gedempte browservensters. Alle 3.000 meetmomenten per zender bevatten geluid. Er waren geen lege audiobuffers of herverbindingen. Beide timers stopten de speler binnen de meetresolutie van één seconde na de ingestelde 25 minuten. Op Radio 10 begon na **Overslaan** om 01:46:23 *Essence (short Version)* van Jason Shaw. Om 01:48:32 schakelde de speler terug naar de uitzending en verscheen *Sovereign Light Cafe* van Keane.

Tijdens die proef toonde Radio 10 om 02:06:32 vijf seconden lang opnieuw de vorige titel. De speellijst liep vooruit op de titel in het geluid. De [regressietest](../core/test/audio_test.cpp) bootst de overgang van Neil Young naar Madonna na. Hij faalde vóór de correctie en slaagt nu. Bij de daaropvolgende live proef toonde de speler *Hung Up*. De lange proef is niet herhaald na die wijziging.

Voor `make replay-web` heb je de lokale opnamen nodig. De [webtest](../desktop/tests/replay.mjs) voert alle 91 titelwissels en 55 speellijstregels in op de oorspronkelijke posities. Na een herverbinding liggen die niet meer elke 64.000 bytes. De herhaling gebruikt daarom dezelfde intervallen van 128 bytes als de Android-engine. Beide spelers herkenden 12 van de 12 reclameblokken en speelden 22 van de 22 gekozen nummers uit, zonder verlies van nieuws of presentatie. Met **Spijkers Met Koppen** aangevinkt vervingen beide spelers de volle 7.200 s in één keer. In die proef speelden 79 van de 79 gekozen nummers uit. De begroeting van de volgende presentator bleef hoorbaar.

### Google Cast, Sonos en Denon

```sh
make receiver-test
```

Deze proef vereist ook Python 3 en FFmpeg. Er gaat geen geluid het netwerk op. Een nagebootste Cast-ontvanger leest het adres uit het echte [LOAD-bericht](https://developers.google.com/cast/docs/media/messages), opent de tijdelijke audiolink op `127.0.0.1` en ontvangt alle 72.873 bytes ongewijzigd. De Android-code maakt de ADTS-koppen. FFmpeg verzorgt voor deze proef de AAC-codering en het teruglezen. Bij 48 kHz kwamen 145.408 stereoframes terug, links 440 Hz op sterkte 0,250 en rechts 660 Hz op sterkte 0,100. De proef controleert ook dat de kanalen niet door elkaar lopen.

De losse tests controleren onder meer de certificaatkeuze, een tweede verbinding na een proefverzoek, het wegvallen van de ontvanger, de Sonos-radio-URI en de bedieningsopdrachten voor een Denon. Na de aanpassing aan het zoeken op wifi vond de Samsung vijf Google Cast-ontvangers, een Denon en een Sonos. De eerste verscheen na 7 ms, de laatste na 176 ms. Dit waren resultaten op één netwerk.

Bij de [toestelproef](../android/app/src/debug/kotlin/nl/youp/radio/RoomSwitchCheck.kt) bleef de UPnP-verbinding van de Samsung actief tijdens **Sky Radio → Radio 10 → Sky Radio**. Bij Sky was de verbinding na 4,568 s gereed en speelde de vervangmuziek na 4,688 s. Na de eerste wissel meldde Radio 10 geluid na 1,585 s. Na de tweede wissel speelde Sky weer vervangmuziek na 3,635 s. De proef eindigde met `paused=true`. Dit zijn tijden van de speler, inclusief bufferen. Ze meten geen akoestische vertraging in de kamer. Het volume bleef ongemoeid. Een fysieke Google Cast-ontvanger en de Denon zijn alleen gevonden.

Deze twee opdrachten in de debugversie zoeken eerst de apparaten en spelen daarna kort af. Vul in de tweede opdracht de exacte naam in van een al eerder gekozen speaker.

```sh
adb shell am instrument -w dev.youp.tussenplaat.debug/nl.youp.radio.RoomCheck
adb shell am instrument -w -e speaker 'Woonkamer' dev.youp.tussenplaat.debug/nl.youp.radio.RoomSwitchCheck
```

Zo controleer je de andere functies op een ontvanger.

1. Zet op hetzelfde wifi-netwerk de ontvanger zacht. Start Radio en kies het apparaat via de luidsprekerknop. Bevestig de eerste Cast-verbinding alleen als je het apparaat herkent.
2. Luister op de ontvanger. De telefoon hoort stil te blijven. Sla een plaat over en controleer of de vervangende muziek en de terugkeer naar de uitzending op dezelfde ontvanger te horen zijn.
3. Probeer een timer van één minuut. Controleer ook of Radio pauzeert als de verbinding wegvalt. Een ontvanger kan zelf enkele seconden geluid bewaren.
4. Start een andere bron op de ontvanger. Verbreek de verbinding vanuit Radio en controleer of die andere bron blijft spelen. Herhaal de proef per model.

## Met de gegevens uit de repo

Voer de opdrachten uit vanuit de hoofdmap met Make, een C++20-compiler en Python 3. De [metingen](data/signals.tsv) bevatten de scores van de geluidsherkenning in tijdvolgorde en per meting het soort titel dat de zender op dat moment doorgaf. De [luisterlabels](data/annotations.tsv) zijn de referentie voor de beoordeling. Ze sturen de detector niet aan.

```sh
make -j2 test
python3 tools/break_stats.py
python3 tools/break_stats.py --until 86400
```

In de draagbare afspeeltest loopt een meegeleverd mp3-bestand als radiosignaal door de buffer. De test voert de gemeten signalen van de echte uitzending in, inclusief alle tussenliggende nieuws- en spraakvensters rond de reclameblokken. Daarnaast speelt hij de gemeten bloklengtes afzonderlijk door, met 10, 12 en 15 seconden vooruitkijktijd. De extra proeven gebruiken 3 s, 14 s, de exacte lengte van *Beach Bum* (52,32 s), één sample korter en langer, 4 s langer en tweeënhalf keer de lengte.

Een tweede decoder leest beide bronnen van begin tot eind. De [controle](../core/test/output.hpp) vergelijkt ongewijzigde radio met het origineel en rekent de mix voor links en rechts na, met maximaal één afrondingsstap verschil in 16 bits. Elke overgang naar radio moet de laatste 1,5 s van de uitgaande plaat gebruiken. Ook een plaat die tijdens een vorig nummer begint, moet helemaal uitspelen. Bij een onderbreking met bekende grenzen moet het eerstvolgende radiofragment precies op het eindpunt van de onderbreking beginnen.

Bij een extra proef bouwt de eerste plaat 30 s vertraging op. Vlak voor het volgende reclameblok houdt de test 30 s aan netwerkpakketten vast en geeft ze daarna tegelijk vrij. De oude tijdsaanduiding viel terug tot nul. Bij een andere proef verkleinde de test de buffer van 12 naar 11 s. De oude speler sprong toen 31,008 s vooruit. In beide gevallen en bij een ongestoorde verbinding bleef de nieuwe speler minstens 29,996 s achter. De controle vond geen ontbrekende samples vóór het blok.

De [muziekproef](../core/test/vibe_test.cpp) gebruikt de [speelgeschiedenis](data/history.tsv) en de laatste negen platen van de [Top 2000 van 2025](https://www.nporadio2.nl/api/charts/npo-radio-2-top-2000-van-2025-12-25). De eerste proef begint na vier titels. Daarna schuift het venster telkens één titel op. De speler vergelijkt iedere beschikbare plaat met de recente stijl, periode, het tempo en de energie, voor de verwachte én alle gemeten bloklengtes. De controle vergelijkt de gekozen plaat met het gemiddelde van de bibliotheek. Dat meet de aansluiting op de gekozen kenmerken. Hoe iemand een overgang beleeft blijft persoonlijk.

Van de negen Top 2000-nummers hadden er vier een geluidsfragment bij NPO. Bij de overige vijf gebruikt de proef het profiel van de artiest. De [herkomst per titel](data/history.tsv) staat in de laatste kolom. De test geeft happy hardcore, gabber, hardstyle, techno en een popnummer van 182 bpm een gunstige speelduur en een passend jaartal. Geen van die vijf komt door de selectie.

## Welke Spotify-opname past?

De [keuzeproef](../core/test/select_test.cpp) combineert de twee echte speelgeschiedenissen met de twaalf gemeten bloklengtes. Na de eerste drie nummers beoordeelt hij iedere nieuwe combinatie. De proef kent de werkelijke bloklengte. Dat maakt dit een test van de keuze bij een bekende duur. In de auto kent Radio vooraf alleen een schatting.

De kandidaten zijn de 88 niet-klassieke opnamen uit de [tabel met 108 nummers](../assets/music/spotify.tsv), aangevuld met een perfect getimed happy-hardcorenummer. Dit is een vaste testverzameling, geen kopie van een privéwachtrij. De speelduur en het tempo komen uit de Spotify-catalogus. Stijl, periode en energie zijn handmatig ingedeeld. Pop telt als verwante stijl, net als de combinatie van soul en funk.

| Geschiedenis | Verwante stijl | Binnen 20 jaar | Binnen 20 s | Gemiddelde afwijking in duur | Tempo | Energie op schaal 0–1 |
|---|---:|---:|---:|---:|---:|---:|
| NPO Radio 2 | 432/432 | 419/432 | 339/432 | 15,28 s | 10,83 bpm | 0,094 |
| Laatste negen van de Top 2000 | 72/72 | 72/72 | 58/72 | 12,50 s | 9,98 bpm | 0,145 |

Het hardcorenummer viel bij alle 504 keuzes af. Voor de Top 2000 kwamen alle gekozen nummers uit 2000 of eerder. De test trekt van de speelduur steeds de drie seconden af die Radio aan het eind weglaat. Een aparte proef controleert onder meer dat NPO Klassiek Bach kan kiezen, dat Electric Light Orchestra bij pop en rock blijft en dat een symfonie met een bevestigde eindtijd na 43 minuten helemaal kan worden overgeslagen.

## Met de originele opname

De mp3-stream bevat 24.000 audiobytes per seconde. ICY geeft om de 64.000 bytes ruimte voor een titel. De recorder haalt de [NPO-speellijst](https://www.nporadio2.nl/api/tracks) ongeveer eens per 15 s op. *Piano Man* stond daarin vanaf 08:27:22, maar verscheen pas om 08:28:04. De opname begint met een pakket oudere audio. Voor de tijdlijn heb ik van elke aankomsttijd de al ontvangen audiolengte afgetrokken en de mediaan genomen, met weglating van de eerste 40 s per verbinding.

De mp3’s van de radio staan alleen op de meetcomputer. De [opnamegegevens](data/capture.json) vermelden de delen, de overlap in bytes en de SHA-256 van het samengevoegde bestand. De afspeeltest leest de echte audio en voegt de ICY-velden op de oorspronkelijke byteposities in. De speellijst komt pas beschikbaar op het moment dat de opnamecomputer het antwoord van NPO binnenkreeg.

```sh
make -j2 verify-capture
make -j2 replay
make -j2 replay-joins
make -j2 replay-show
```

De eerste opdracht controleert de hash en maakt de vingerafdrukken, detectiescores en muziekmetingen opnieuw. De tweede speelt de uitzending met de standaardinstellingen af door dezelfde C++-code die de telefoon aanroept. Iedere stap voert 20 ms radio aan en vraagt 20 ms stereogeluid op. De controle eindigt bij de laatste uitgegeven radiosample, omdat de speler altijd een stukje vooruitkijkt.

Bij de tempocontrole begint hetzelfde fragment van 71 s op zes plaatsen, met 0, 1, 2, 10, 42 en 83 mp3-frames verschil. Bij de eerste 39 platen versprong de oude schatting zes keer meer dan 10 bpm. Bij *On My Soul* telde de speler soms 65 en soms 130 bpm. Een mp3-frame duurt 24 ms. De speler meet nu elke 2 ms hoeveel het volume in 10 ms stijgt. Zo wegen alle vijf mogelijke posities van de framegrens mee. Bij dezelfde 39 platen bleef het verschil steeds onder 10 bpm. Dit meet de herhaalbaarheid. Een regelmatige dubbele of halve tel kan nog steeds een verkeerd tempo geven.

De precisie per seconde is het aantal terecht overgeslagen reclameseconden gedeeld door alle overgeslagen seconden. Ook de overgeslagen Ster-jingle drukt deze score. De recall deelt dezelfde teller door de werkelijke reclameduur. Een blok telt als gevonden bij een unieke overeenkomst met minimaal de helft van het gelabelde blok. Het percentage onterecht overgeslagen presentatietijd gebruikt alleen de handmatig gelabelde dj-fragmenten als noemer. Nieuwstijd en doorgelaten reclame staan apart in seconden.

## Een heel programma overslaan

De proef `make replay-show` speelt dezelfde hele uitzending met *Spijkers Met Koppen* aangevinkt. De [gids van zaterdag](../android/app/src/test/resources/npo2-saturday.html) geeft 12 tot 14 uur op. Om 11:59:54 begon de presentator al over de nieuwsmuziek, vlak na de eerste reeks spots. De speler rekent de uitloop van een reclameblok in de laatste 12 s voor de geplande wissel bij het gekozen programma. Zo hoor je ook die aankondiging niet. De extra ruimte van 12 s is gebaseerd op die ene overgang. Als de vorige presentator na de reclame nog even terugkomt, kan ook die zin verdwijnen.

De speler verving de reclame vóór *Spijkers*, alle 7.200 programmaseconden en de laatste 31 s reclame door 66 hele nummers. Ook de liveoptredens, het slotlied en de nieuwsblokken vielen er dus onder. Pas toen het laatste nummer uitliep, kwam de radio terug. De overgang was 2,166 s voor Joriens eerste woord klaar. De controle vond de hele begroeting van 7,65 s terug. De tijdgrens valt op een andere zaterdag mogelijk anders.

## Afstemmen midden in een blok

De [opstartproef](../core/test/join_test.cpp) zonder opnames begint elke seconde met een lege detector. Per start voert hij alleen signalen in die volledig binnen de beschikbare audio vallen. Bij de tweede meting ziet de detector ook de voorafgaande 21,5 s, zonder titel. De proef telt of de eerste hoorbare sample binnen een spot, presentatie of journaal valt. Een gemiste start telt hier één keer. In de doorlopende afspeelproef telt de tijd in seconden.

`make replay-joins` gebruikt twee echte, afzonderlijk gecodeerde live opnames en de afspeelmotor van de app. Frame 0 van de 96 kbps-opname komt overeen met mp3-frame 451.913 van de 192 kbps-opname. Dat is 10.845,912 s na het begin. De controle gebruikt de gemeten onderlinge voorsprong van 903 mp3-frames bij het verbinden. Elke seconde binnen een reclameblok begint een nieuwe sessie, vanaf één seconde na de eerste spotgrens. Ook het midden van ieder gesprek en bulletin langer dan drie seconden komt aan bod. Bij radio vergelijkt de test de eerste 20 ms per sample met de 192 kbps-bron.

Bij 12 s vooruitkijktijd miste de losse 192 kbps-stream 224 van de 2.294 starts tijdens reclame. Met de eerdere audio miste de speler er geen. De proef met twee echte streams vond 398 overeenkomsten bij 398 pogingen. Van de 383 starts tijdens reclame werden er zonder eerdere audio 21 gemist en met eerdere audio geen. Bij de overige vijftien starts ging geen gesprek of nieuws verloren.

## Zelf een uitzending opnemen

Kies voor elke opname een nieuwe map. Voor de onafhankelijke vergelijking van herkenningsgeluiden zijn ook FFmpeg en NumPy nodig. De code bewaart de Icecast- en speellijstgegevens naast de muziek.

```sh
python3 tools/capture.py captures/nieuw --minutes 180 --compare-minutes 45 --history-minutes 60
python3 tools/prepare.py captures/nieuw-samen captures/nieuw
make -j2 build/measure
./build/measure captures/nieuw-samen > captures/nieuw-samen/signals.tsv
python3 tools/survey.py captures/replay/npo2.mp3 > build/overeenkomsten.tsv
```

De laatste opdracht vergelijkt fragmenten binnen de oorspronkelijke opname. De [zoektijden](data/probes.tsv) verwijzen naar die uitzending. Gebruik voor een nieuwe opname eigen luistertijden. Bij een herverbinding accepteert de voorbereiding alleen delen waarvan de overlappende bytes overeenkomen. Houd opnames met een gat apart.

## Afstemmen op Sky Radio en Radio 10

Met `make replay-sky` controleer je de [bestanden](data/triton.sha256), de fingerprint en de grenzen van de blokken met ICY-titels. Met `make replay-web` doorloopt de [webspeler](../desktop/tests/triton.mjs) ook de nieuwe verbindingen op het moment dat de [berichten](data/triton-cues.tsv) binnenkwamen. Je hebt hiervoor de originele mp3’s nodig. De getallen hieronder zijn seconden vanaf de start van de verbinding. Ze beschrijven het overgeslagen stuk radio, inclusief de marge rond de jingle. Het volledige vervangnummer kan langer duren.

| Opname | Overgeslagen | Hele nummers |
|---|---:|---:|
| Sky met openingsspot | 0–20,08 | 1 |
| Sky zonder openingsspot | niets | 0 |
| Sky midden in reclame | 0–356,45 | 4 |
| Sky vóór twaalf uur | 76,20–442,50 | 3 |
| Sky om half één | 140,62–512,04 | 3 |
| Radio 10 met openingsspot en lopende reclame | 0–114,43 | 1 |
| Radio 10 midden in reclame | 0–23,18 | 1 |
| Sky om 12.59.32 uur, met openingsspot | 0–15,08 en 67,87–73,95 | 2 |
| Sky om 12.59.52 uur, zonder openingsspot | 47,49–53,57 | 1 |
| Sky om half twee, met Disney-actie | 1.264,70–1.675,42 | 4 |
| Sky om twee uur, met nieuws | 1.092,74–1.448,25 | 3 |
| Radio 10 om twee uur, met de Belastingdienst | 214,65–539,32 | 2 |

Alle 25 gestarte nummers op deze twaalf verbindingen speelden uit. De [analyse](break-analysis.md#sky-radio-en-radio-10-bij-het-verbinden) beschrijft de beluisterde spots en de tijden van de jingles. Deze steekproef zegt niets over toekomstige campagnes die geen bruikbare markering meesturen.

Bij de herhaling van 19 december liet versie 0.8.1 vanaf 1.126,24 s weer radio horen. De losse overheidsspot was toen nog niet begonnen. Versie 0.8.2 kwam terug op 1.157,22 s, na de slottune op 1.157,04 s. Dat gold voor de gesimuleerde externe speler en voor de [webspeler met alleen muziektitels](../desktop/tests/music-titles.mjs). In die laatste proef speelden alle zes vervangnummers over beide blokken uit.

Bij Radio 10 bevatte het eerste pakket al 30 s geluid, inclusief een openingsspot van 15 s. De speler begon op 17,78 s, toen de muziek al liep. Het fragment van 640 s eindigt na de losse overheidsspot en het daaropvolgende nieuws, vóór het volgende reclameblok. In 0.8.2 kwam de radio terug op 508,35 s en was de hele spot nog te horen. In 0.8.3 kwam de radio terug op 539,32 s. Bij een extra herhaling met alleen muziektitels was dat 539,31 s. De spot eindigde volgens de zender op 539,173 s.

Met `make replay-android` test je ook de tweede verbinding van 12.59 uur. De [Android-test](../android/app/src/replay/kotlin/nl/youp/radio/NativeReplayTest.kt) geeft het oorspronkelijke NIX18-bericht dezelfde ouderdom als bij ontvangst. De eerste vervanging mag pas beginnen bij de sponsor na de verkeersinformatie. Met `make test` controleer je zonder opnames beide volgordes waarin een actuele melding van 29,996 s en de jingle van Sky of Radio 10 de speler kunnen bereiken.

## Radio 10 terugluisteren

Met `make replay-radio10` controleer je de SHA-256 van de lokale opname, de twee tonen en de terugkeer via de afspeelmotor. De [proef](../core/test/stations_test.cpp) speelt de drie verbindingen na met de [opgenomen titels](data/station-events.tsv) op hun oorspronkelijke byteposities. De tweede en derde verbinding bevatten respectievelijk 374.950 en 241.423 bytes die al eerder binnenkwamen. Radio herkent die overlap. De afspeelklok volgt de audiobytes, inclusief de overgang tussen de verbindingen.

De overgang naar muziek begon op 309,740 s. De speler mikte op 189,197 s. De gesimuleerde externe speler gaf na 190 s het einde aan. De radio kwam op 496,720 s terug en liep zonder sprong door tot 518,680 s, voorbij de aankondiging en het begin van de volgende plaat. De proef zonder opname in `make test` onderzoekt losse tonen, een lege titel, identieke velden tussen spots en een ontbrekend eindsignaal.

Met `make replay-stations` controleer je ook drie handmatige wissels met de echte uitzending en een gesimuleerde externe speler. De uitvoercontrole volgt elk radiomonster tot de overgang, eist stilte tijdens de vervanging en controleert de doorlopende afspeelpositie vanaf de terugkeer. De [controlesommen](data/stations.sha256) horen bij de lokale opnamen.

| Zender | Wat werd overgeslagen | Overgang vanaf | Terug bij |
|---|---|---:|---|
| NPO Radio 5 | Tavares | 85,504 s | 261,500 s, vlak voor de eerste zin van de presentator |
| NPO Klassiek | Sibelius, *De bard* | 50,504 s | 334,500 s, applaus vóór de toelichting |
| Radio 10 | Billy Ocean | 40,748 s | 159,765 s, de Top 4000-jingle voor Blondie |

Bij de proef met Sibelius is ook de [gepubliceerde speellengte](https://www.npoklassiek.nl/api/tracks) van 10:35 ingevoerd. Radio vroeg om 344,834 s. De vervanging van 330 s bleek lang genoeg doordat de presentator eerder begon. De andere twee proeven gebruiken alleen de titels in de stream. De aparte keuzeproef controleert de tijdschatting met de speellijst van Radio 10.

Dezelfde opdracht speelt de vier [opnamen rond 16.00 uur](break-analysis.md#de-uurwisseling-van-1600-uur) af met de oorspronkelijke intervallen tussen titelvelden. NPO Radio 2 stuurde iedere 64.000 audiobytes een veld, de andere zenders iedere 16.000 bytes. De test controleert alle posities tussen de overgangen, ook in het nieuws en het verkeersbericht. De onderstaande tijden zijn seconden binnen elke opname. De muziekdoelen houden rekening met de vertraging die het vorige nummer al opleverde.

| Zender | Begin van de overgang | Radio terug | Gewenste speelduur |
|---|---:|---:|---:|
| Radio 10 vóór het nieuws | 127,660 s | 434,280 s | 308,757 s |
| Radio 10 na het verkeer | 557,580 s | 790,770 s | 233,260 s |
| NPO Radio 5 | 138,550 s | 393,090 s | 256,086 s |
| NPO Radio 2 vóór het nieuws | 202,430 s | 391,730 s | 212,643 s |
| NPO Radio 2 na het verkeer | 565,990 s | 724,280 s | 210,851 s |

Op Radio 10 liep de uitzending door van 434,280 tot 558,330 s, inclusief de laatste 0,750 s waarin de radio zachter werd. Op NPO Klassiek liep de speler zonder wissel door tot 850,504 s. De grenzen en de timing voor Radio 10 en Radio 5 zijn op deze opname afgesteld. De proef controleert of de speler die overgangen blijft maken.

Voor een nieuwe opname van alle vier de zenders kun je `uv run --no-project tools/capture.py captures/vier --minutes 60 --extra-minutes 60` gebruiken. De recorder bewaart voor alle zenders de audiobytes en ICY-velden. Voor NPO Radio 2 bewaart hij ook de antwoorden van de speellijst.

## Spotify op de Samsung in versie 0.4.0

Deze proef gebruikt de echte Spotify-app en slaat op verzoek het midden van één nummer over. Zet in Spotify Crossfade op 0 s, pauzeer een afspeellijst op de telefoon en kies Spotify in Radio. De test bewaart de eerste schone radio na het blok. Hij controleert de radio-uitvoer zonder die op de luidspreker te zetten. Spotify is hoorbaar. De eerste proef gebruikt hetzelfde fragment van 330 s als de lokale proef. De tweede proef gebruikt live radio en vraagt met de knop om een volgende Spotify-plaat. Begin de live proef buiten een reclameblok.

```sh
dd if=captures/replay/npo2.mp3 bs=24000 skip=9624 count=330 status=none | adb -d shell -T run-as dev.youp.tussenplaat.debug dd of=cache/campaign-test.mp3 bs=65536
adb -d shell am instrument -w -r -e spotify last15 dev.youp.tussenplaat.debug/nl.youp.radio.SpotifyBreakCheck
adb -d shell am instrument -w -r -e spotify last15 -e next yes dev.youp.tussenplaat.debug/nl.youp.radio.RadioCheck
```

De Samsung bood zowel directe links als zoekopdrachten aan de mediasessie aan. Bij de toestelproef startte geen van beide een nummer. De keuze via `skipToQueueItem` startte het gewenste nummer wel. De proef startte Spotify bij 46,720 s in de opname zonder handmatige opdracht. De laatste spot eindigde op 256,687 s. Bij alle drie de proeven begon de radio op 256,750 s, 63 ms na de laatste spot.

| Wachtrij met bekende duur | Doel | Gekozen lengte | Resterend bij pauze | Eerste radio na doorspoelen |
|---|---:|---:|---:|---:|
| 22 van 22 | 211,387 s | 212,946 s | 2,989 s | 11,187 s |
| 8 van 32 | 211,387 s | 221,053 s | 2,889 s | 10,907 s |
| 13 van 32 | 211,387 s | 228,320 s | 2,889 s | 11,080 s |

De toestelproef spoelt Spotify door tot 15 s voor het einde en voert de opgenomen radio versneld aan. Hij controleert de radiobuffer, de stilte tijdens het nummer en de eerste radio in de teruggaande mix. De gemeten tijd is die van de mediasessie en de radio-uitvoer. De test meet geen geluidsdruk in een auto. De volledige speelduur zonder doorspoelen wordt in de afspeelproeven op de computer gecontroleerd.

Tijdens de live proef begon na de tweede tik een andere Spotify-plaat. Na de opdracht **Naar live** pauzeerde Spotify op 244,031 van 246,840 s. Radio hervatte de uitzending. Beide proeven eindigden met `INSTRUMENTATION_CODE: -1`. De extra beveiliging van de proef hoefde Spotify niet te stoppen. Laat Crossfade in Spotify op 0 s. Bij een eerdere meting met 6 s kondigde Spotify de volgende titel al 5,95 s voor het einde aan.

## Samsung en Android Auto in versie 0.4.0

De app is getest op een Samsung SM-S938B met Android 17 (API 37). De test in de debugversie gebruikt de Android-mediabrowser en de publieke afspeelknoppen van de service. Hij controleert het zenderoverzicht, de speellijst, de live audio en de beschikbaarheid van alle dertien nummers. Begin buiten de reclame. De test vraagt tijdens het eerste nummer om terug te gaan naar live en controleert de verstreken tijd voordat hij de radio pauzeert en stopt.

```sh
make android
adb -d install --user 0 -r android/app/build/outputs/apk/debug/app-debug.apk
adb -d shell am instrument -w -r dev.youp.tussenplaat.debug/nl.youp.radio.RadioCheck
```

In de toesteltest van 10.50 uur was de extra vertraging bij de start 0 ms boven de ingestelde 12 s. *Impact Moderato* duurt 75.624 ms. Na 76.146 ms meldde de mediasessie dat de radio weer speelde. De test slaagde met `INSTRUMENTATION_CODE: -1`. De rapportage van de app ververst elke halve seconde. De controles per sample gebeuren in de afspeeltest op de computer.

De tweede toesteltest stuurt 330 s van de echte opname door dezelfde decoder en mixer in de APK. Hij laat de foutieve titel van Miss Montreal gedurende het hele fragment staan. De telefoon speelt hierbij geen geluid af. De test gebruikt alleen de cache van de debugversie en verwijdert beide tijdelijke bestanden na afloop.

```sh
dd if=captures/replay/npo2.mp3 bs=24000 skip=9624 count=330 status=none | adb -d shell -T run-as dev.youp.tussenplaat.debug dd of=cache/campaign-test.mp3 bs=65536
adb -d shell am instrument -w -r dev.youp.tussenplaat.debug/nl.youp.radio.ReplayCheck
```

In de Samsung-test begon de overgang naar muziek op 46,710 s in dit fragment. De campagne begint op 47,556 s. De drie nummers speelden uit. De eerste radio in de teruggaande mix lag rond 256,792 s, vlak na de laatste spot op 256,687 s. De extra vertraging bedroeg 12,308 s. De tijd op de telefoon is afgeleid uit de blokken van 20 ms en de mp3-frames van 24 ms. De afspeeltest op de computer controleert de precieze positie.

Bij de herhaling op dezelfde Samsung met versies 0.2.0 en 0.4.0 kwam de radio terug op 256,776 s met 12,324 s extra vertraging. De proef opende hetzelfde fragment ook op 49,920 s, midden in de spot. Met eerdere audio klonk vanaf de eerste 20 ms muziek. Zonder die context kwam de spot door. Op de telefoon komen beide fragmenten uit één bestand. De afzonderlijke live verbindingen worden op de computer getest.

Voor de volgende proef hoeft geen opname naar de telefoon. Begin midden in een uitzending. De test opent de echte gids en stream. Hij vervangt alleen voor deze sessie het huidige programma door muziek.

```sh
adb -d shell am instrument -w -r dev.youp.tussenplaat.debug/nl.youp.radio.ProgrammeCheck
```

Om 12.57 uur leverde de [NPO-gids](https://www.nporadio2.nl/programmering) op de Samsung *Spijkers Met Koppen* op. Met de drie andere filters uit kwam vanaf het eerste blok van 20 ms *Impact Moderato* uit de mixer. Na het verwijderen van de keuze speelde dat nummer door. Beide stille toestelproeven gaven `INSTRUMENTATION_CODE: -1` terug en ruimden hun bestanden op. De controles veranderden geen voorkeuren.

De [Android-test](../android/app/src/test/kotlin/nl/youp/radio/FocusTest.kt) geeft de geregistreerde luisteraar een melding, een gesprek en blijvend verlies van audiofocus. De melding onderbrak de speler nul keer. Op het toestel is gecontroleerd dat de app [automatische demping](https://developer.android.com/media/optimize/audio-focus) toestaat. Er is geen echt WhatsApp-bericht verstuurd. De [schermtest](../android/app/src/test/kotlin/nl/youp/radio/ProgrammeGuideTest.kt) opent de instellingen en controleert annuleren, opslaan en het verwijderen van een keuze. Beide tests draaien met Robolectric op Android API 36.

Voor de [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu) heb je een telefoon met USB-foutopsporing en een werkende Android Auto-testserver nodig. Start de server in de ontwikkelaarsopties van Android Auto. De telefoon moet de lokaal geïnstalleerde media-app kunnen tonen. Kijk bij een ontbrekende app naar de instelling voor onbekende bronnen in die ontwikkelaarsopties. Voor distributie via Google Play geldt de [controle voor auto-apps](https://developer.android.com/training/cars/distribute).

Zo start je de hier gebruikte Linux-test met de meegeleverde SDK-configuratie van 1280 × 720. De aparte bibliotheekmap is nodig als de Desktop Head Unit op dit systeem de C++-runtime niet kan vinden. Laat `--headless` weg voor een venster.

```sh
auto="$ANDROID_HOME/extras/google/auto"
libs="$ANDROID_HOME/ndk/27.1.12297006/toolchains/llvm/prebuilt/linux-x86_64/lib/x86_64-unknown-linux-gnu"
adb -d forward --no-rebind tcp:5277 tcp:5277 &&
  LD_LIBRARY_PATH="$libs${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" "$auto/desktop-head-unit" --headless -c "$auto/config/default_720p.ini" --adb=127.0.0.1:5277
```

1. Open Radio in de appkiezer. Kies **Zenders**. Speel alle zenders om de beurt af, inclusief Sky Radio. Ga steeds met de pijl terug. Controleer titel, artiest, zenderlogo, vertraging en filterstand.
2. Tik tijdens de radio op de muzieknoot. Bij een gekoppelde Spotify-wachtrij verschijnt de knop voor het volgende nummer. Tik daarop en controleer de titelwissel. Tik daarna op het antennesymbool. De tekst **Na dit nummer live** verschijnt. Zonder Spotify speelt een lokaal nummer tot het einde.
3. Wacht tot de radio terugkomt en pauzeer met de afspeelknop. Laat voor een proef met automatische herkenning de speler zonder handmatige acties door een uurwissel lopen.
4. In de console van de simulator werken `tap x y`, `screenshot controle.png` en `quit`. De posities hangen af van de indeling die Android Auto kiest. Verwijder daarna alleen de door deze test gemaakte poortkoppeling.

```sh
adb -d forward --remove tcp:5277
```

Op de verbonden Samsung en de Desktop Head Unit 2.0 voor Linux pasten de vier tegels op één scherm. Bij de laatste controle om 15.41 uur klopten de logo’s en titels bij iedere wissel. Radio 10 speelde *The Worker*, NPO Radio 5 gaf *Magical Mystery Tour* door, NPO Klassiek *Winterdromen* en NPO Radio 2 *Treat People With Kindness*. Tijdens de proef met de twee knoppen maakte de muzieknoot bij Radio 10 plaats voor ⏭. Het Spotify-nummer veranderde van *By Your Side* naar *Like a Tattoo*. De pauzeknop pauzeerde beide mediasessies.

De eerste handmatige proef om 10.37 uur liet *Pop Star* doorlopen toen ik om live radio vroeg. Na de terugkeer zag ik de titel van de uitzending. Bij de volgende proef toonde de auto **Billy Ocean · NPO Radio 2 · Live · Filter aan**. Dit is een test van de geprojecteerde gebruikersinterface en de mediasessie. De luidsprekers van een echte auto en de beoordeling door Google Play vallen buiten deze meting.
