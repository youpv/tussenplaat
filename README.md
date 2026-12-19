# Radio

Android-speler voor NPO Radio 2. Tijdens de reclame hoor je een heel nummer uit de muziekbibliotheek van de app. Je kunt je eigen mp3’s toevoegen. De speler bewaart intussen de uitzending op je telefoon.

## Luisteren

Kies NPO Radio 2 en druk op afspelen. **Reclame overslaan** staat bij de eerste start aan. Het nieuws en de presentator blijven hoorbaar. In de instellingen kun je die twee ook afzonderlijk overslaan en de vooruitkijktijd van 10 tot 15 seconden instellen. De standaard is 12 seconden. De zender en je verbinding kunnen zelf ook voor vertraging zorgen.

Met **Naar muziek** start je zelf een nummer. In Android Auto is dat de muzieknoot. **Naar live** is het antennesymbool. Als je tijdens een nummer naar live wilt, wacht de speler tot het nummer afgelopen is. Tijdens een herkend reclameblok bewaart hij de uitzending vanaf het einde van dat blok. Zo hoor je alsnog het begin van het nieuws of de volgende plaat. De tijd achter live is de extra vertraging boven op de vooruitkijktijd.

Een gewone melding mag de muziek even zachter zetten. Bij een telefoongesprek kan Android het afspelen pauzeren. De app verandert het volume van je telefoon niet.

## Een programma overslaan

Ga op de telefoon naar **Instellingen → Programma’s overslaan**. Vink bijvoorbeeld **Spijkers Met Koppen** aan en tik op **Opslaan**. De keuze blijft per zender bewaard en geldt ook in Android Auto. Het hele tijdvak wordt muziek, inclusief nieuws en liveoptredens. Haal je het vinkje weg, dan speelt het lopende nummer uit.

De speler volgt de [dagindeling van NPO Radio 2](https://www.nporadio2.nl/programmering) op het punt waar jij luistert. Bij vertraging hoor je dus eerst het voorgaande programma af. De lijst bevat ook [programma’s van andere dagen](https://www.nporadio2.nl/programmas). Zonder actuele gids zoekt de app de programmanaam in de stream. Als de zender alleen songtitels doorgeeft, kan de wissel dan te laat komen. Controleer bij een gewijzigde programmanaam het vinkje opnieuw.

## Geluidskwaliteit en dataverbruik

Je hoort de [stereostream van 192 kbps](https://icecast.omroep.nl/radio2-bb-mp3). Dat kost ongeveer 86 MB audio per uur. Als het filter aanstaat, haalt de app bij het inschakelen ook eenmalig tot 384 KiB op uit de [stream van 96 kbps](https://icecast.omroep.nl/radio2-sb-mp3). Daar zit zo’n 22 seconden eerdere uitzending in. De app zoekt daarin naar de vorige reclamejingle. Alleen de 192 kbps-stream gaat naar de luidsprekers.

Een onbekende spot zonder jingle kan nog doorkomen. Ook als de tweede verbinding te laat is, kun je bij het inschakelen een deel van een spot horen. Tik in dat geval op **Naar muziek**. Als de app het blok vervolgens herkent, gaat hij na het nummer verder bij het einde van de reclame.

## Muziek op je telefoon

De app bevat dertien instrumentale nummers van [Jason Shaw](https://audionautix.com/creative-commons-music.php) en [Kevin MacLeod](https://incompetech.com/music/royalty-free/faq.html). In de [muziekverantwoording](assets/music/CREDITS.txt) staan de links per nummer en de [licentie](https://creativecommons.org/licenses/by/4.0/). Je hebt geen abonnement of thuisserver nodig.

Tijdens een heel programma hoor je na een tijdje dezelfde nummers terug. Bij de muziek van vlak voor twaalf uur pasten acht van de dertien nummers goed genoeg voor de afspeellijst. Voeg voor lange uitzendingen ook eigen muziek toe.

Via de bestandskiezer voeg je eigen mp3’s van 15 seconden tot 15 minuten toe. De app bewaart een kopie in de eigen opslag. Genre, artiest, titel en jaar helpen bij de selectie. De speler meet ook tempo en energie. Bij een onbekende artiest is een ingevuld genre belangrijk. De speler laat onherkenbare stijlen en genres zoals happy hardcore buiten de selectie.

De speler kijkt naar de laatste platen op de zender. Voor nummers uit de [Top 2000 van 2025](https://www.nporadio2.nl/nieuws/top2000/467529e3-adee-43d0-a02d-c7e310a743f9/dit-is-de-npo-radio-2-top-2000-lijst-van-2025) kan hij het jaar opzoeken aan de hand van de titel en artiest. Bij andere nummers gebruikt hij zo mogelijk een schatting per artiest. Het jaartal in de [meegeleverde catalogus](assets/music/catalog.tsv) beschrijft de stijlperiode van een instrumentaal nummer.

## Waarom deze opzet

De telefoon en Android Auto bedienen dezelfde [Media3-service](https://developer.android.com/training/cars/media). Android Auto tekent zelf de zenderlijst en de afspeelknoppen. Kotlin regelt de bediening, audiofocus en netwerkverbinding. Een C++-bibliotheek verwerkt de mp3-gegevens en mixt beide bronnen voor één AudioTrack. Daardoor kan de offline test dezelfde audiocode uitvoeren als de telefoon.

[Expo Audio](https://docs.expo.dev/versions/latest/sdk/audio/) biedt afspelen en meldingsbediening. Voor de eigen audiobuffer, de mix per sample en de [mediabibliotheek voor de auto](https://developer.android.com/media/media3/session/serve-content) is hier alsnog Android-code nodig. Met alleen Android als doel volstaat Kotlin voor de buitenkant. Lokale muziek kan ook zonder tweede afspeelsessie door dezelfde mixer. [Spotify staat het mengen met andere audio via zijn platform niet toe](https://developer.spotify.com/policy).

## Bouwen

Gebruik JDK 17, Android SDK 37, NDK 27.1.12297006 en CMake 3.22.1. Voor de tests op de computer heb je Make en een C++20-compiler nodig. De app ondersteunt Android 9 en hoger op arm64 en x86-64.

```sh
make test
make android
```

De [debug-APK](android/app/build/outputs/apk/debug/app-debug.apk) verschijnt na de build. De app verwerkt geluid lokaal. Voor de live uitzending, de speellijst en de hoesjes gebruikt hij internet. De [meetresultaten](docs/break-analysis.md) beschrijven welke onderbrekingen we werkelijk hoorden.

De [testhandleiding](docs/verification.md) beschrijft de afspeelproeven, de opname en de controles op een Samsung en in Android Auto. De ruwe radio-opname blijft lokaal. De scores en de gelabelde tijdlijn staan in de repo, zodat je de detector ook zonder de uitzending kunt testen.

## Een zender toevoegen

Voeg de stream, de parser voor de speellijst, de zoeknamen en het pictogram toe aan [Station.kt](android/app/src/main/kotlin/nl/youp/radio/Station.kt). Voor het overslaan van hele programma’s geef je ook een [programmagids](android/app/src/main/kotlin/nl/youp/radio/ProgrammeGuide.kt) mee. Registreer voor dezelfde id een eigen detector met herkenningsgeluiden en gemeten bloklengtes in [detectorFor](core/src/npo2.cpp). De detector vult de [tijdlijn](core/src/breaks.hpp) met reclame, nieuws en presentatie. De audiobuffer, de muziekkeuze, de bediening en de overgangen werken vervolgens voor beide zenders. Test de markeringen eerst op een live opname van de nieuwe zender.

De mp3-decoder is [minimp3](https://github.com/lieff/minimp3/tree/1e6bba12c4e0a9dbe6f6df3f2b63948afd408a13), opgenomen onder [CC0](core/vendor/minimp3/LICENSE).
