# De speler testen

## Resultaat op de uitzending van 19 december

De eerste twee uur dienden voor de afstelling. Daarna volgde de gemiste campagne van 10.57 uur. De derde rij begint om 11:51:08, na het vastleggen van de aangepaste reclameherkenning in `07a934c`. De opname rond 12 en 13 uur kwam pas daarna binnen. Deze indeling geldt voor reclame. De afbakening van de optionele nieuwsfunctie en de programmafilter zijn later nog aangepast.

| Uitzending | Blokken gevonden | Precisie in tijd | Recall in tijd | Verloren presentatie | Doorgelaten reclame |
|---|---:|---:|---:|---:|---:|
| Afstelling, eerste 2 uur | 4/4 | 98,427% | 100% | 0 van 1.319,510 s | 0 van 628,220 s |
| Herhaling met de gemelde spot | 2/2 | 99,417% | 100% | 0 van 956,574 s | 0 van 454,197 s |
| Latere uitzending | 4/4 | 98,822% | 100% | 0 van 2.764,854 s | 0 van 837,466 s |
| Samen | 10/10 | 98,832% | 100% | 0 van 5.040,938 s | 0 van 1.919,883 s |

De standaardinstellingen gaven 100% precisie en recall per blok. Er waren geen extra blokken, 0% onterechte skips tijdens gesprekken en 0 s verlies van het NOS Journaal. De gelabelde presentatie omvat ook interviews en sketches voor publiek. De lagere precisie in tijd komt vooral doordat de speler de Ster-stem en het fluitje ook overslaat. De luisterlabels komen van één zaterdag. Nieuwe campagnes zonder herkenbaar geluid blijven een risico.

De opname van 17.648,832 s leverde 19 volledig afgespeelde nummers en tien overgangen terug naar radio op. Bij 750.807.936 ongemengde stereosamples was het verschil met de uitzending nul. De speler had geen haperingen en eindigde 29,93 s achter de ingestelde buffer. De aparte afspeelproeven telden 70 gevallen, 268 hele nummers en 87 gecontroleerde overgangen naar radio. Geen nummer werd afgebroken.

De aparte nieuwsstand herkende 99,959% van het gelabelde nieuws. Bij lange aankondigingen over de NOS-muziek verdween ook 25,528 s presentatie. De presentatiestand herkende 83,790% van de gesprekken en liet het volledige nieuws staan. Beide opties staan standaard uit.

Bij 396 keuzes op basis van 39 platen uit de uitzending pasten 388 keuzes bij de genrecombinaties uit de test. De gemiddelde absolute verschillen waren 8,5 jaar, 14,8 bpm en 0,050 op de energieschaal van 0 tot 1. In de Top 2000-proef vielen alle 66 keuzes binnen rock of pop. De verschillen waren 5,6 jaar, 17,1 bpm en 0,112 energie. Bij een proef van twee uur na de laatste plaat van de ochtend koos de speler 64 nummers uit acht passende titels. De zes laatst gespeelde nummers kwamen bij de volgende keuze niet terug.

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

## Afstemmen midden in een blok

De [opstartproef](../core/test/join_test.cpp) zonder opnames begint elke seconde met een lege detector. Per start voert hij alleen signalen in die volledig binnen de beschikbare audio vallen. Bij de tweede meting ziet de detector ook de voorafgaande 21,5 s, zonder titel. De proef telt of de eerste hoorbare sample binnen een spot, presentatie of journaal valt. Een gemiste start telt hier één keer. In de doorlopende afspeelproef telt de tijd in seconden.

`make replay-joins` gebruikt twee echte, afzonderlijk gecodeerde live opnames en de afspeelmotor van de app. Frame 0 van de 96 kbps-opname komt overeen met mp3-frame 451.913 van de 192 kbps-opname. Dat is 10.845,912 s na het begin. De controle gebruikt de gemeten onderlinge voorsprong van 903 mp3-frames bij het verbinden. Elke seconde binnen een reclameblok begint een nieuwe sessie, vanaf één seconde na de eerste spotgrens. Ook het midden van ieder gesprek en bulletin langer dan drie seconden komt aan bod. Bij radio vergelijkt de test de eerste 20 ms per sample met de 192 kbps-bron.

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

## Samsung en Android Auto

De app is getest op een Samsung SM-S938B met Android 17 (API 37). De test in de debugversie gebruikt de Android-mediabrowser en de publieke afspeelknoppen van de service. Hij controleert het zenderoverzicht, de speellijst, de live audio en de beschikbaarheid van alle dertien nummers. Begin buiten de reclame. De test vraagt tijdens het eerste nummer om terug te gaan naar live en controleert de verstreken tijd voordat hij de radio pauzeert en stopt.

```sh
make android
adb -d install --user 0 -r android/app/build/outputs/apk/debug/app-debug.apk
adb -d shell am instrument -w -r nl.youp.radio/.RadioCheck
```

In de toesteltest van 10.50 uur was de extra vertraging bij de start 0 ms boven de ingestelde 12 s. *Impact Moderato* duurt 75.624 ms. Na 76.146 ms meldde de mediasessie dat de radio weer speelde. De test slaagde met `INSTRUMENTATION_CODE: -1`. De rapportage van de app ververst elke halve seconde. De controles per sample gebeuren in de afspeeltest op de computer.

De tweede toesteltest stuurt 330 s van de echte opname door dezelfde decoder en mixer in de APK. Hij laat de foutieve titel van Miss Montreal gedurende het hele fragment staan. De telefoon speelt hierbij geen geluid af. De test gebruikt alleen de cache van de debugversie en verwijdert beide tijdelijke bestanden na afloop.

```sh
dd if=captures/replay/npo2.mp3 bs=24000 skip=9624 count=330 status=none | adb -d shell -T run-as nl.youp.radio dd of=cache/campaign-test.mp3 bs=65536
adb -d shell am instrument -w -r nl.youp.radio/.ReplayCheck
```

In de Samsung-test begon de overgang naar muziek op 46,710 s in dit fragment. De campagne begint op 47,556 s. De drie nummers speelden uit. De eerste radio in de teruggaande mix lag rond 256,792 s, vlak na de laatste spot op 256,687 s. De extra vertraging bedroeg 12,308 s. De tijd op de telefoon is afgeleid uit de blokken van 20 ms en de mp3-frames van 24 ms. De afspeeltest op de computer controleert de precieze positie.

Versie 0.2.0 op dezelfde Samsung gaf bij de herhaling een terugkeer op 256,776 s en 12,324 s extra vertraging. De proef opende hetzelfde fragment ook op 49,920 s, midden in de spot. Met eerdere audio klonk vanaf de eerste 20 ms muziek. Zonder die context kwam de spot door. Op de telefoon komen beide fragmenten uit één bestand. De afzonderlijke live verbindingen worden op de computer getest.

Voor de volgende proef hoeft geen opname naar de telefoon. Begin midden in een uitzending. De test opent de echte gids en stream. Hij vervangt alleen voor deze sessie het huidige programma door muziek.

```sh
adb -d shell am instrument -w -r nl.youp.radio/.ProgrammeCheck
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

1. Open Radio in de appkiezer. Kies **Zenders** en **NPO Radio 2**. Controleer titel, artiest, zender, vertraging en filterstand.
2. Tik tijdens de radio op de muzieknoot. De titel verandert in die van een nummer uit de lokale bibliotheek. Tik tijdens dat nummer op het antennesymbool. De tekst **Na dit nummer live** verschijnt. Het nummer moet blijven spelen.
3. Wacht tot de radio terugkomt en pauzeer met de afspeelknop. Laat voor een proef met automatische herkenning de speler zonder handmatige acties door een uurwissel lopen.
4. In de console van de simulator werken `tap x y`, `screenshot controle.png` en `quit`. De posities hangen af van de indeling die Android Auto kiest. Verwijder daarna alleen de door deze test gemaakte poortkoppeling.

```sh
adb -d forward --remove tcp:5277
```

Op de verbonden Samsung en de Desktop Head Unit 2.0 voor Linux werkten zenderkeuze, afspelen, pauzeren en de twee extra knoppen. De eerste handmatige proef om 10.37 uur liet *Pop Star* doorlopen toen ik om live radio vroeg. Na de terugkeer zag ik de titel van de uitzending. Bij de volgende proef toonde de auto **Billy Ocean · NPO Radio 2 · Live · Filter aan**. Dit is een test van de geprojecteerde gebruikersinterface en de mediasessie. De luidsprekers van een echte auto en de beoordeling door Google Play vallen buiten deze meting.
