# Handleiding

De [README](../README.md) laat zien wat Tussenplaat is. Hier staat hoe alles werkt.

Met Tussenplaat luister je op Android, in Android Auto en op je computer naar **NPO Radio 2, NPO Radio 5, NPO Klassiek, Radio 10 en Sky Radio**. Tijdens reclame hoor je muziek. Is het nummer nog bezig als de uitzending verdergaat? Dan bewaart Tussenplaat het vervolg tot het nummer is afgelopen.

## Op Windows en Ubuntu

Open `build/Radio.html` in Chrome of Edge en druk op afspelen. Je kunt dit ene bestand meenemen naar een andere computer. Er zit muziek bij en je hebt alleen internet nodig voor de zenders, speellijsten en hoesjes. Je hoeft geen server te starten.

- Met **1** tot en met **5** wissel je van zender. Met **Spatie** pauzeer je, **S** slaat de plaat over en **L** gaat terug naar live. Druk op **?** voor de overige toetsen.
- **Spotify koppelen** laat Tussenplaat tijdens reclame een nummer in de Spotify-app op je computer starten. Dat werkt op Linux. Voer in de map van Tussenplaat één keer `desktop/radio --install` uit en open Tussenplaat daarna vanuit je programmamenu. Lees verder bij [Spotify op je computer](#spotify-op-je-computer).
- Het hartje bewaart een plaat. **Mijn muziek** laat je ook terugzoeken wat je hebt gehoord. Bij **Ontdekken** vind je bijpassende Spotify-nummers. Klik je op een link, dan pauzeert Tussenplaat en open je Spotify apart.
- Via **Mijn muziek** voeg je eigen mp3-, FLAC- en WAV-bestanden toe, tot 200 MB per bestand en 512 MB samen. Ze blijven in het geheugen tot je het venster sluit. De speler stuurt ze nergens heen. Je voorkeuren, bewaarde nummers en de laatste honderd beluisterde nummers blijven in de browser als die lokale opslag toestaat. Je kunt de geschiedenis wissen en uitzetten.
- In browsers met een minispeler opent het vensterknopje naast de maan een klein bedieningspaneel dat boven je andere vensters blijft. De luidsprekerknop laat zien hoe je het geluid naar een ander apparaat stuurt.

## Een plaat overslaan

Druk op **Overslaan** of op de muzieknoot om de rest van de radioplaat te vervangen. Op je telefoon kun je ook het Spotify-nummer zelf overslaan. Een lokaal nummer speelt uit.

Wil je die plaat op geen enkele zender meer horen? Kies dan binnen tien seconden **Voortaan overslaan**. Tussenplaat onthoudt de combinatie van artiest en titel op dit apparaat. Zodra de zender die doorgeeft, vervangt de speler de plaat. Hij houdt haar ook buiten de muziekkeuze. Kies **Weer toestaan** of pas de lijst later aan onder **Instellingen → Nummers overslaan**. Bij late titelgegevens kun je het begin nog horen.

Onder **Instellingen → Artiesten overslaan** staat een lijst die je zelf aanvult, tot honderd namen. De lijst begint leeg. Met het kruisje sta je een artiest weer toe. Een aparte schakelaar geldt voor Israëlische bands, waaronder [Temper City](https://www.top40.nl/temper-city/self-aware-44729). Die staat standaard uit. Ze gelden ook voor samenwerkingen, lokale muziek en Spotify-suggesties. Een cover door een andere artiest mag wel.

De [bandlijst](../core/src/bands_il.inc) gebruikt groepsnamen uit [MusicBrainz](https://musicbrainz.org/doc/Style/Artist#Main_area) en staat op je apparaat. Bij een ontbrekende artiest, een andere schrijfwijze of een gedeelde naam kan de speler zich vergissen.

## Slaaptimer

Tik op de maan. Kies 15, 30, 45, 60 of 90 minuten, vul zelf 1 tot 720 minuten in of kies **Na dit nummer**. Een timer op tijd draait het eigen geluid van Tussenplaat de laatste vijf seconden zachter. Spotify regelt zijn volume zelf. De keuze **Na dit nummer** stopt bij de volgende titel, uiterlijk na 15 minuten. Dat voorkomt dat de radio de hele nacht aanblijft als een zender stopt met het doorgeven van titels.

## In de auto

Open **Tussenplaat → Zenders**. Tik op de tegel van een zender om meteen te luisteren. Met de pijl linksboven ga je terug naar de vijf tegels. De app onthoudt de laatst gekozen zender. Tijdens radio wissel je met de vorige- en volgendetoets op het stuur van zender als de auto die toetsen aan Tussenplaat doorgeeft.

Stond de radio nog op een speaker in huis? Tik in de auto op afspelen of op een zender, dan komt het geluid uit de auto. Na een nummer uit Spotify meldt Tussenplaat zich opnieuw, zodat Android Auto de radio weer toont.

| Knop | Tijdens de radio | Tijdens Spotify |
|---|---|---|
| Muzieknoot of ⏭ | Vervangt de rest van het radionummer door muziek | Kiest een ander passend nummer |
| Antenne | Gaat naar de uitzending met de ingestelde buffer | Gaat na dit nummer naar live |
| Pauze | Pauzeert de radio | Pauzeert ook Spotify |

Als de zender een eindtijd doorgeeft, controleert Tussenplaat of de titel en artiest kloppen. Bij Radio 10 helpen de tussenpozen tussen de laatste nummers om de speelduur te schatten. Tussenplaat wacht voor de terugkeer op een echte titelwissel of een herkende onderbreking. Druk je tijdens een praatje op de muzieknoot, dan hoor je één nummer. Bij een uitblijvende titelwissel geldt voor onbevestigde titels een grens van acht minuten.

## Luisteren

**Reclame overslaan** staat standaard aan. Op NPO Radio 2 kun je ook nieuws en presentatie afzonderlijk uitzetten. De app kijkt 10 tot 15 seconden vooruit, standaard 12. De tijd achter live op het scherm is de extra vertraging boven op die buffer. Tijdens een herkend reclameblok bewaart de speler de uitzending vanaf het einde van dat blok. Zo hoor je alsnog het begin van het nieuws of de volgende plaat. Loop je verder achter dan het blok lang is, dan slaat de speler het zonder vulmuziek over en loop je meteen weer minder achter.

Zet je de radio aan tijdens reclame, dan hoor je muziek tot de uitzending weer begint. Dat nummer hoeft niet uit te spelen, tenzij je er al meer dan de helft van hebt gehoord. In de laatste seconden van een blok wacht de app even en begint hij meteen met de radio.

Na een korte pauze gaat de radio verder waar je was. Duurde de pauze langer dan de zender nog kan aanvullen, bij NPO Radio 2 ongeveer 24 seconden, dan ga je verder bij live.

Een gewone melding mag de muziek even zachter zetten. Bij een telefoongesprek kan Android het afspelen pauzeren. De app verandert het volume van je telefoon niet.

## Spotify op je telefoon

Zet in Spotify onder **Instellingen → Afspelen → Crossfade** de schuif op **0 s**. Anders hoor je aan het einde al een stukje van de volgende plaat. Pauzeer een passende afspeellijst op deze telefoon. Tik in Tussenplaat op **Spotify koppelen**. De eerste keer opent Android het scherm voor meldingstoegang. Zet Tussenplaat daar aan en ga terug, dan is de koppeling klaar. Android vraagt die toestemming voor de [bediening van de andere mediasessie](https://developer.android.com/reference/android/media/session/MediaSessionManager). Tussenplaat verwerkt geen berichten.

Tussenplaat zoekt ook buiten je wachtrij. De app gebruikt de Spotify-links in de recente speellijst van de NPO en vraagt de [muziekdienst van Spotify op Android](https://developer.android.com/reference/androidx/media3/session/MediaBrowser) om meer nummers van de artiest op de radio. Die zoekfunctie is alleen beschikbaar als de geïnstalleerde Spotify-app haar openstelt. Tussenplaat weegt stijl, periode, tempo, energie en de geschatte tijd tot de uitzending verdergaat. De laatste zes radioplaten vallen af.

Als Spotify [afspelen op nummer-ID](https://developer.android.com/reference/android/media/session/MediaController.TransportControls#playFromMediaId(java.lang.String,%20android.os.Bundle)) ondersteunt, kan Tussenplaat een gevonden plaat aanvragen. De speler controleert of Spotify die plaat ook echt start. Blijft de vorige titel staan, dan probeert hij een passende keuze uit maximaal 32 volgende nummers in je wachtrij. Op je scherm staat **Spotify · ontdekt** bij een bevestigde keuze buiten de wachtrij en **Spotify · wachtrij** als Tussenplaat daaruit koos. Een gepauzeerde afspeellijst blijft dus handig. Voor NPO Klassiek kies je een klassieke lijst. Als Spotify niet beschikbaar is of op een ander apparaat speelt, hoor je lokale muziek.

Wil je zelf kiezen? **Ontdek op Spotify** toont suggesties, ook met een lege wachtrij. Tik op een titel om Tussenplaat te pauzeren en het nummer in Spotify te openen.

Op de geteste Samsung gaf Spotify geen speelduur mee aan de wachtrij. Voor 108 opnamen heeft Tussenplaat [muziekgegevens](../assets/music/spotify.tsv) aan boord. Voor andere nummers kan de app de speelduur opvragen bij de openbare Spotify-speler met de opname-ID. Als dat mislukt, heeft Tussenplaat minder informatie om op tijd te kiezen. De wachtrij blijft in het geheugen.

De [ontwikkelregels van Spotify](https://developer.spotify.com/policy) beperken het combineren van Spotify met andere streams en het mengen van audio. Tussenplaat gebruikt daarom geen Spotify SDK of Web API om zelf muziek te streamen. De Spotify-app speelt het nummer op je telefoon af.

Spotify en Tussenplaat spelen via twee mediasessies. Tussenplaat laat de uitzending geleidelijk wegvallen en weer opkomen. De Spotify-app regelt haar eigen volume. Tussenplaat vraagt Spotify **3 seconden voor het einde** te pauzeren. De werkelijke pauze kan een fractie later vallen. Lokale nummers lopen helemaal uit. Duurt het blok langer, dan kiest Tussenplaat nog een nummer.

## Spotify op je computer

Op Linux bedient `desktop/radio` de Spotify-app via [MPRIS](https://specifications.freedesktop.org/mpris-spec/latest/), dezelfde weg die je mediatoetsen gebruiken. Tussenplaat start een nummer, volgt de speelduur en pauzeert de app 3 seconden voor het einde. Het is gemaakt voor [Spotifast](https://github.com/crmne/spotifast) en de app van Spotify. Je hoeft geen ontwikkelaarsaccount te maken en Tussenplaat krijgt je wachtwoord niet te zien.

Speelt de app al iets, dan blijft Tussenplaat eraf en hoor je andere muziek. Start een nummer niet binnen 3 seconden, dan ook. Zet crossfade in de app uit.

Het programma levert de pagina op `http://127.0.0.1:48660`, alleen voor deze computer. Het stopt een paar minuten nadat je het laatste tabblad sluit. De browser bewaart instellingen per adres. Bewaarde nummers uit het losse bestand `Radio.html` zie je daar dus niet. Met `desktop/radio --uninstall` haal je Tussenplaat weer uit het programmamenu.

## Luisteren op je tv of luidspreker

Verbind je telefoon en ontvanger met hetzelfde wifi-netwerk. Tik bovenin op de luidspreker, geef zo nodig [toegang tot het lokale netwerk](https://developer.android.com/privacy-and-security/local-network-permission) en kies het apparaat. Bij een nieuwe Google Cast-ontvanger vraagt Tussenplaat je de digitale vingerafdruk te bevestigen. Doe dat alleen op een vertrouwd netwerk.

Speelt Spotify tijdens een reclameblok? Kies gewoon je speaker. **Nu casten** pauzeert Spotify en start de radiomix op de speaker. Met **Na dit nummer** blijft de plaat op je telefoon spelen tot het gebruikelijke eindpunt. Tik nogmaals op het castsymbool om de overstap te annuleren of alsnog meteen te casten.

De telefoon houdt de uitzending bij en stuurt de gefilterde mix naar de speaker. Tijdens reclame hoor je daar muziek uit de gekozen map of uit Radio. Spotify-audio blijft op je telefoon. Bij een zenderwissel blijft de verbinding open. Valt de ontvanger weg, dan pauzeert Radio. Met **Afspelen** probeer je opnieuw dezelfde ontvanger. Speelt er vijf minuten niets, sluit je de app of ben je weg van dat wifi-netwerk, dan laat Tussenplaat de speaker los.

Tussenplaat stuurt het geluid 4 seconden vooruit, zodat een korte wifi-storing niet hoorbaar is. Een zenderwissel of overgeslagen nummer hoor je op de speaker dus ook 4 seconden later. De buffer op je telefoon is tijdens het casten 4 seconden groter.

Je regelt het volume met de schuif onder de naam van de speaker of met de volumetoetsen van je telefoon. Bij een vaste uitgang kun je het geluid in de stream zelf zachter zetten. Reageert de speaker even niet, dan blijft het geluid zoals het was en probeert de app het opnieuw.

De app probeert [Google Cast](https://developers.google.com/cast/docs/media) en zoekt via UPnP naar [Sonos](https://docs.sonos.com/docs/supported-audio-formats) en DLNA-ontvangers zoals sommige [Denon-versterkers](https://manuals.denon.com/AVRX8500H/NA/EN/download.php?filename=%2FAVRX8500H%2FNA%2FEN%2Fpdf%2FAVRX8500H_NA_EN.pdf#page=124). De ontvanger moet een doorlopende AAC-stream met ADTS-koppen aankunnen. Dit hangt af van het model. De [afspeelproef](verification.md) lukte op een echte UPnP-speaker. Google Cast is gecontroleerd met een nagebootste ontvanger. Een proef met een tv en een Denon-versterker staat nog open.

## Een programma overslaan

Ga naar **Instellingen → Programma’s overslaan**. Kies op je computer de NPO-zender en zoek bijvoorbeeld op **Spijkers**. Zet de schakelaar aan. Op je telefoon vink je het programma aan en tik je op **Opslaan**. Je keuze blijft per zender op dit apparaat bewaard. De telefoon geeft die ook door aan Android Auto.

Tijdens het hele programma hoor je muziek, ook als het nieuws begint of er iemand live optreedt. Zet je de schakelaar uit, dan speelt het lopende nummer uit.

De speler volgt de [dagindeling van NPO Radio 2](https://www.nporadio2.nl/programmering) op het punt waar jij luistert. Bij vertraging hoor je dus eerst het voorgaande programma af. De lijst bevat ook [programma’s van andere dagen](https://www.nporadio2.nl/programmas). Zonder actuele gids zoekt de app de programmanaam in de stream. Als de zender alleen songtitels doorgeeft, kan de wissel dan te laat komen. Controleer bij een gewijzigde programmanaam het vinkje opnieuw.

## Geluidskwaliteit en dataverbruik

De drie NPO-zenders leveren 192 kbps stereo, ongeveer 86 MB audio per uur. [Radio 10](https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3) en [Sky Radio](https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3) leveren 128 kbps stereo, ongeveer 58 MB per uur. Het dataverbruik van Spotify komt daarbij.

Bij de NPO haalt de app met het filter aan ook bij het afstemmen eenmalig tot 384 KiB op uit de stream van 96 kbps. Op [NPO Radio 2](https://icecast.omroep.nl/radio2-sb-mp3) bevatte die zo’n 22 seconden eerdere uitzending. De speler gebruikt deze audio om een eerdere reclamejingle te vinden. Je hoort de [192 kbps-stream](https://icecast.omroep.nl/radio2-bb-mp3).

Radio 10 en Sky Radio voegen soms een losse spot toe als je verbinding maakt. Tussenplaat gebruikt de duur uit het bericht dat bij die verbinding hoort. Als dat bericht te laat komt of ontbreekt, kun je alsnog reclame horen. Ook bij het inschakelen midden in een reclameblok kan je een spot horen. Tik in dat geval op de muzieknoot. De [metingen per zender](break-analysis.md) beschrijven waar het filter is getest.

## Muziek op je telefoon

De app bevat dertien instrumentale nummers van [Jason Shaw](https://audionautix.com/creative-commons-music.php) en [Kevin MacLeod](https://incompetech.com/music/royalty-free/faq.html). In de [muziekverantwoording](../assets/music/CREDITS.txt) staan de links per nummer en de [licentie](https://creativecommons.org/licenses/by/4.0/). Je hebt geen abonnement of thuisserver nodig.

Tijdens een heel programma hoor je na een tijdje dezelfde nummers terug. Bij de muziek van vlak voor twaalf uur pasten acht van de dertien nummers goed genoeg voor de afspeellijst. Voeg voor lange uitzendingen ook eigen muziek toe.

Kies **Instellingen → Muziekmap kiezen**. Tussenplaat speelt de mp3-, FLAC- en WAV-bestanden uit die map en de submappen, en geeft ze voorrang. Zodra het eerste nummer klaar is, schakelt Tussenplaat Spotify uit. Je kunt Spotify later weer aanzetten. **Map loskoppelen** laat je bestanden staan en laat de huidige plaat uitspelen.

De app meet elk nummer één keer door en bewaart alleen het resultaat. Wat klaar is, speelt meteen mee, ook als de radio al aanstaat. Bij elke start en als je de instellingen opent, zoekt Tussenplaat zelf naar nieuwe, gewijzigde en verwijderde bestanden. Een map kan 5.000 nummers bevatten. Ook bestanden zonder volledige tags doen mee.

Muziek op je telefoon, een SD-kaart of een USB-stick speelt vanaf de plek waar die staat. Haal je de kaart eruit, dan gebruikt de app de meegeleverde nummers tot de kaart terug is. Van een map in een andere app, zoals een netwerkschijf, maakt Tussenplaat eerst een kopie van maximaal 1 GB, zodat een nummer niet hapert.

**Afwisseling.** Een nummer komt pas terug als minstens de helft van je muziek is geweest. Tussenplaat onthoudt dat ook na een herstart of zenderwissel, en kiest liever niet twee keer achter elkaar dezelfde artiest.

Via **Losse bestanden toevoegen** kies je eigen nummers van 15 seconden tot 15 minuten. De app bewaart een kopie in de eigen opslag. Genre, artiest, titel en jaar helpen bij de selectie. De speler meet ook tempo en energie. Zonder genre doet een nummer ook mee, het past dan alleen minder precies. Genres zoals happy hardcore slaat de speler over.

De speler kijkt naar de laatste platen op de zender. Voor nummers uit de [Top 2000 van 2025](https://www.nporadio2.nl/nieuws/top2000/467529e3-adee-43d0-a02d-c7e310a743f9/dit-is-de-npo-radio-2-top-2000-lijst-van-2025) kan hij het jaar opzoeken aan de hand van de titel en artiest. Bij andere nummers gebruikt hij zo mogelijk een schatting per artiest. Het jaartal in de [meegeleverde catalogus](../assets/music/catalog.tsv) beschrijft de stijlperiode van een instrumentaal nummer.

## Waarom deze opzet

De telefoon en Android Auto bedienen dezelfde [Media3-service](https://developer.android.com/training/cars/media). Android Auto tekent zelf de zenderlijst en de afspeelknoppen. Kotlin regelt de bediening, audiofocus en netwerkverbinding. Een C++-bibliotheek verwerkt de mp3-gegevens en mixt de radio en lokale muziek voor één AudioTrack. Daardoor kan de offline test dezelfde audiocode uitvoeren als de telefoon.

[Expo Audio](https://docs.expo.dev/versions/latest/sdk/audio/) biedt afspelen en meldingsbediening. Voor de eigen audiobuffer, de mix per sample en de [mediabibliotheek voor de auto](https://developer.android.com/media/media3/session/serve-content) is hier alsnog Android-code nodig. De webspeler gebruikt dezelfde C++-code via WebAssembly. Een apart werkproces leest de radio en levert de mix aan een AudioWorklet. Spotify speelt zelf de muziek. Op de Samsung reageerde de app op [een keuze uit de wachtrij](https://developer.android.com/reference/android/media/session/MediaController.TransportControls#skipToQueueItem(long)). Een directe link en een zoekopdracht startten in diezelfde proef geen nummer.

## Bouwen

Gebruik JDK 17, Android SDK 37, NDK 27.1.12297006 en CMake 3.22.1. Voor de tests op de computer heb je Make en een C++20-compiler nodig. De app ondersteunt Android 9 en hoger op arm64 en x86-64.

```sh
make test
make android
make web
```

Bouw de webversie op Linux x86-64 met Node.js 22 en de Clang-compiler uit dezelfde Android NDK. Stel `ANDROID_HOME` of `ANDROID_NDK_HOME` in. Naast het losse bestand maakt `make web` een statische site in `build/web`. Zet voor die variant alle bestanden uit `build/web` samen op een HTTPS-host.

De debug-APK verschijnt na de build in `android/app/build/outputs/apk/debug`. Die staat als aparte app naast de versie uit een release. `make release` maakt een ondertekende APK als je een eigen sleutel hebt ingesteld in `~/.config/tussenplaat/signing.properties`. De app verwerkt geluid lokaal. Voor de live uitzending, de speellijst en de hoesjes gebruikt hij internet. De [meetresultaten](break-analysis.md) beschrijven welke onderbrekingen we werkelijk hoorden.

De [testhandleiding](verification.md) beschrijft de afspeelproeven, de opname en de controles op een Samsung en in Android Auto. De ruwe radio-opname blijft lokaal. De scores en de gelabelde tijdlijn staan in de repo, zodat je de detector ook zonder de uitzending kunt testen.

## Een zender toevoegen

Voeg de stream, de parser voor de speellijst, de zoeknamen en het pictogram toe aan [Station.kt](../android/app/src/main/kotlin/nl/youp/radio/Station.kt). Voor het overslaan van hele programma’s geef je ook een [programmagids](../android/app/src/main/kotlin/nl/youp/radio/ProgrammeGuide.kt) mee. Voeg de zender ook toe aan [de webspeler](../desktop/site/stations.js) en de zenderlijst in [de WebAssembly-koppeling](../desktop/wasm/bridge.cpp). Registreer voor dezelfde id een eigen detector met herkenningsgeluiden en gemeten bloklengtes in [detectorFor](../core/src/npo2.cpp). De detector vult de [tijdlijn](../core/src/breaks.hpp) met reclame, nieuws en presentatie. De audiobuffer, de muziekkeuze, de bediening en de overgangen werken vervolgens voor alle zenders. Test de markeringen eerst op een live opname van de nieuwe zender.

De mp3-decoder is [minimp3](https://github.com/lieff/minimp3/tree/1e6bba12c4e0a9dbe6f6df3f2b63948afd408a13), opgenomen onder [CC0](../core/vendor/minimp3/LICENSE). FLAC en WAV gaan via [dr_libs](https://github.com/mackron/dr_libs/tree/dfbebc36e7a17a0f9511798c1bd77d96f0e74413), in het [publieke domein](../core/vendor/dr_libs/LICENSE). Hogere bemonstering dan 48 kHz en 24 bits rekent Tussenplaat om naar 48 kHz en 16 bits.
