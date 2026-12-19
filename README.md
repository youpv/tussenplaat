# Radio

Luister op je telefoon of in Android Auto naar **NPO Radio 2, NPO Radio 5, NPO Klassiek en Radio 10**. Tijdens reclame kan Radio een nummer uit je Spotify-wachtrij of je eigen mp3’s afspelen. De uitzending loopt op de achtergrond door. Als de muziek langer duurt dan het reclameblok, bewaart Radio het vervolg op je telefoon.

## In de auto

Open **Radio → Zenders**. Tik op de tegel van een zender om meteen te luisteren. Met de pijl linksboven ga je terug naar de vier tegels. De app onthoudt de laatst gekozen zender. Tijdens radio wissel je met de vorige- en volgendetoets op het stuur van zender als de auto die toetsen aan Radio doorgeeft.

| Knop | Tijdens de radio | Tijdens Spotify |
|---|---|---|
| Muzieknoot of ⏭ | Vervangt de rest van het radionummer door muziek | Kiest een ander nummer uit de wachtrij |
| Antenne | Gaat naar de uitzending met de ingestelde buffer | Gaat na dit nummer naar live |
| Pauze | Pauzeert de radio | Pauzeert ook Spotify |

Als de zender een eindtijd doorgeeft, controleert Radio of de titel en artiest kloppen. Bij Radio 10 helpen de tussenpozen tussen de laatste nummers om de speelduur te schatten. Radio wacht voor de terugkeer op een echte titelwissel of een herkende onderbreking. Druk je tijdens een praatje op de muzieknoot, dan hoor je één nummer. Bij een uitblijvende titelwissel geldt voor onbevestigde titels een grens van acht minuten.

## Luisteren

**Reclame overslaan** staat standaard aan. Op NPO Radio 2 kun je ook nieuws en presentatie afzonderlijk uitzetten. De app kijkt 10 tot 15 seconden vooruit, standaard 12. De tijd achter live op het scherm is de extra vertraging boven op die buffer. Tijdens een herkend reclameblok bewaart de speler de uitzending vanaf het einde van dat blok. Zo hoor je alsnog het begin van het nieuws of de volgende plaat.

Een gewone melding mag de muziek even zachter zetten. Bij een telefoongesprek kan Android het afspelen pauzeren. De app verandert het volume van je telefoon niet.

## Spotify op je telefoon

Zet in Spotify onder **Instellingen → Afspelen → Crossfade** de schuif op **0 s**. Anders hoor je aan het einde al een stukje van de volgende plaat. Pauzeer een passende afspeellijst op deze telefoon. Kies in Radio **Instellingen → Spotify als muziekbron** en geef Radio meldingstoegang. Android vraagt die toestemming voor de [bediening van de andere mediasessie](https://developer.android.com/reference/android/media/session/MediaSessionManager). Radio verwerkt geen berichten.

Radio kiest uit maximaal 32 volgende nummers in je Spotify-wachtrij. De app vergelijkt de recente platen op de zender met genre, periode, tempo en energie voor zover bekend. Ook de resterende zendtijd telt mee. Zet voor NPO Klassiek een klassieke afspeellijst klaar. Zonder bruikbare wachtrij of bij afspelen op een ander apparaat schakelt Radio over op lokale muziek.

Op de geteste Samsung gaf Spotify geen speelduur mee aan de wachtrij. Voor 108 opnamen heeft Radio [muziekgegevens](assets/music/spotify.tsv) aan boord. Voor andere nummers kan de app de speelduur opvragen bij de openbare Spotify-speler met de opname-ID. Als dat mislukt, heeft Radio minder informatie om op tijd te kiezen. De wachtrij blijft in het geheugen.

Spotify en Radio spelen via twee mediasessies. Radio laat de uitzending geleidelijk wegvallen en weer opkomen. De Spotify-app regelt haar eigen volume. Radio vraagt Spotify **3 seconden voor het einde** te pauzeren. De werkelijke pauze kan een fractie later vallen. Lokale nummers lopen helemaal uit. Duurt het blok langer, dan kiest Radio nog een nummer.

## Een programma overslaan

Ga op de telefoon naar **Instellingen → Programma’s overslaan**. Vink bijvoorbeeld **Spijkers Met Koppen** aan en tik op **Opslaan**. De keuze blijft per zender bewaard en geldt ook in Android Auto. Het hele tijdvak wordt muziek, inclusief nieuws en liveoptredens. Haal je het vinkje weg, dan speelt het lopende nummer uit.

De speler volgt de [dagindeling van NPO Radio 2](https://www.nporadio2.nl/programmering) op het punt waar jij luistert. Bij vertraging hoor je dus eerst het voorgaande programma af. De lijst bevat ook [programma’s van andere dagen](https://www.nporadio2.nl/programmas). Zonder actuele gids zoekt de app de programmanaam in de stream. Als de zender alleen songtitels doorgeeft, kan de wissel dan te laat komen. Controleer bij een gewijzigde programmanaam het vinkje opnieuw.

## Geluidskwaliteit en dataverbruik

De drie NPO-zenders leveren 192 kbps stereo, ongeveer 86 MB audio per uur. [Radio 10](https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3) levert 128 kbps stereo, ongeveer 58 MB per uur. Het dataverbruik van Spotify komt daarbij.

Bij de NPO haalt de app met het filter aan ook bij het afstemmen eenmalig tot 384 KiB op uit de stream van 96 kbps. Op [NPO Radio 2](https://icecast.omroep.nl/radio2-sb-mp3) bevatte die zo’n 22 seconden eerdere uitzending. De speler gebruikt deze audio om een eerdere reclamejingle te vinden. Je hoort de [192 kbps-stream](https://icecast.omroep.nl/radio2-bb-mp3).

Een onbekende spot zonder jingle kan nog doorkomen. Ook bij het inschakelen midden in een reclameblok kan je een spot horen. Tik in dat geval op de muzieknoot. De [metingen per zender](docs/break-analysis.md) beschrijven waar het filter is getest.

## Muziek op je telefoon

De app bevat dertien instrumentale nummers van [Jason Shaw](https://audionautix.com/creative-commons-music.php) en [Kevin MacLeod](https://incompetech.com/music/royalty-free/faq.html). In de [muziekverantwoording](assets/music/CREDITS.txt) staan de links per nummer en de [licentie](https://creativecommons.org/licenses/by/4.0/). Je hebt geen abonnement of thuisserver nodig.

Tijdens een heel programma hoor je na een tijdje dezelfde nummers terug. Bij de muziek van vlak voor twaalf uur pasten acht van de dertien nummers goed genoeg voor de afspeellijst. Voeg voor lange uitzendingen ook eigen muziek toe.

Via de bestandskiezer voeg je eigen mp3’s van 15 seconden tot 15 minuten toe. De app bewaart een kopie in de eigen opslag. Genre, artiest, titel en jaar helpen bij de selectie. De speler meet ook tempo en energie. Bij een onbekende artiest is een ingevuld genre belangrijk. De speler laat onherkenbare stijlen en genres zoals happy hardcore buiten de selectie.

De speler kijkt naar de laatste platen op de zender. Voor nummers uit de [Top 2000 van 2025](https://www.nporadio2.nl/nieuws/top2000/467529e3-adee-43d0-a02d-c7e310a743f9/dit-is-de-npo-radio-2-top-2000-lijst-van-2025) kan hij het jaar opzoeken aan de hand van de titel en artiest. Bij andere nummers gebruikt hij zo mogelijk een schatting per artiest. Het jaartal in de [meegeleverde catalogus](assets/music/catalog.tsv) beschrijft de stijlperiode van een instrumentaal nummer.

## Waarom deze opzet

De telefoon en Android Auto bedienen dezelfde [Media3-service](https://developer.android.com/training/cars/media). Android Auto tekent zelf de zenderlijst en de afspeelknoppen. Kotlin regelt de bediening, audiofocus en netwerkverbinding. Een C++-bibliotheek verwerkt de mp3-gegevens en mixt de radio en lokale muziek voor één AudioTrack. Daardoor kan de offline test dezelfde audiocode uitvoeren als de telefoon.

[Expo Audio](https://docs.expo.dev/versions/latest/sdk/audio/) biedt afspelen en meldingsbediening. Voor de eigen audiobuffer, de mix per sample en de [mediabibliotheek voor de auto](https://developer.android.com/media/media3/session/serve-content) is hier alsnog Android-code nodig. Met alleen Android als doel volstaat Kotlin voor de buitenkant. Spotify speelt zelf de muziek. Op de Samsung reageerde de app op [een keuze uit de wachtrij](https://developer.android.com/reference/android/media/session/MediaController.TransportControls#skipToQueueItem(long)). Een directe link en een zoekopdracht startten in diezelfde proef geen nummer.

## Bouwen

Gebruik JDK 17, Android SDK 37, NDK 27.1.12297006 en CMake 3.22.1. Voor de tests op de computer heb je Make en een C++20-compiler nodig. De app ondersteunt Android 9 en hoger op arm64 en x86-64.

```sh
make test
make android
```

De [debug-APK](android/app/build/outputs/apk/debug/app-debug.apk) verschijnt na de build. De app verwerkt geluid lokaal. Voor de live uitzending, de speellijst en de hoesjes gebruikt hij internet. De [meetresultaten](docs/break-analysis.md) beschrijven welke onderbrekingen we werkelijk hoorden.

De [testhandleiding](docs/verification.md) beschrijft de afspeelproeven, de opname en de controles op een Samsung en in Android Auto. De ruwe radio-opname blijft lokaal. De scores en de gelabelde tijdlijn staan in de repo, zodat je de detector ook zonder de uitzending kunt testen.

## Een zender toevoegen

Voeg de stream, de parser voor de speellijst, de zoeknamen en het pictogram toe aan [Station.kt](android/app/src/main/kotlin/nl/youp/radio/Station.kt). Voor het overslaan van hele programma’s geef je ook een [programmagids](android/app/src/main/kotlin/nl/youp/radio/ProgrammeGuide.kt) mee. Registreer voor dezelfde id een eigen detector met herkenningsgeluiden en gemeten bloklengtes in [detectorFor](core/src/npo2.cpp). De detector vult de [tijdlijn](core/src/breaks.hpp) met reclame, nieuws en presentatie. De audiobuffer, de muziekkeuze, de bediening en de overgangen werken vervolgens voor alle zenders. Test de markeringen eerst op een live opname van de nieuwe zender.

De mp3-decoder is [minimp3](https://github.com/lieff/minimp3/tree/1e6bba12c4e0a9dbe6f6df3f2b63948afd408a13), opgenomen onder [CC0](core/vendor/minimp3/LICENSE).
