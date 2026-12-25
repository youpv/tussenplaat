# Reclame op NPO Radio 2 en de andere zenders

**Een programmanaam is geen reclamegrens.** Om 10 uur bleef dezelfde titel staan tijdens twee reclameblokken, het NOS Journaal, het weer en de ANWB. Om 10.57 uur kwam er zelfs een spot vóór de Ster-jingle, met een songtitel in beeld.

Op zaterdag 19 december 2026 heb ik de [live uitzending](https://icecast.omroep.nl/radio2-bb-mp3) vanaf 08:16:08 opgenomen, de overgangen beluisterd en terugkerende geluiden vergeleken. De tijden zijn aankomsttijden in Nederland. De [luisterlabels](data/annotations.tsv) geven ook de positie vanaf het eerste mp3-frame. De grens tussen spot en jingle is tot op enkele tientallen milliseconden te horen. Onder een pratende dj is de grens minder scherp.

## Lengte en opbouw

Een blok loopt van de eerste spot tot de gitaar na de laatste. Stiltes en korte scheiders tellen mee. De Ster-jingles aan de buitenkant staan apart in de labels.

| Van | Tot | Eerste en laatste spot | Spots | Duur |
|---|---|---|---:|---:|
| 08:57:57 | 09:00:04 | Kwantum tot Nederlands Dagblad | 8 | 126,985 s |
| 09:02:31 | 09:04:14 | Xenos tot Kwantum | 6 | 102,985 s |
| 09:56:27 | 09:59:34 | ReumaNederland tot Scapino Ballet | 13 | 187,170 s |
| 10:03:12 | 10:06:43 | Ziggo tot Kwantum | 17 | 211,080 s |
| 10:57:20 | 11:00:49 | Van A naar Beter tot Museumkaart | 12 | 209,131 s |
| 11:04:23 | 11:08:28 | LOI tot Veneta | 16 | 245,066 s |
| 11:56:25 | 11:59:50 | Kwantum tot Volero | 16 | 204,968 s |
| 12:02:53 | 12:05:55 | Vandebron tot Stihl | 12 | 181,172 s |
| 12:55:36 | 12:58:53 | Designer Outlet tot Eye Wish | 13 | 197,056 s |
| 13:02:04 | 13:06:18 | ABN AMRO MeesPierson tot Lundify | 15 | 254,270 s |
| 13:57:13 | 14:00:31 | Wehkamp tot Ditto | 14 | 198,216 s |
| 14:03:41 | 14:06:37 | Primera tot Zonneplan | 12 | 176,060 s |

De twaalf blokken duurden samen 2.294,159 s. Het kortste duurde 102,985 s, de mediaan was 197,636 s en het langste duurde 254,270 s. Alle zes uurwissels hadden twee blokken. Ik hoorde deze zaterdag geen los Ster-blok op het halve uur. De afspeelproeven gebruiken daarom zowel de afzonderlijke blokken als de hele reeks met nieuws en presentatie.

**Afstelling.** In de eerste twee uur duurden de vier blokken samen 628,220 s. Het minimum was 102,985 s, de mediaan 157,078 s en het maximum 211,080 s. Het tweede blok was de ene keer 24 s korter en de andere keer bijna 24 s langer dan het eerste. De speler gebruikt daarom voor beide één eerste schatting van 157,078 s. Hij trekt de al opgebouwde vertraging daarvan af bij de muziekkeuze. Het echte eindsignaal bepaalt waar de radio verdergaat.

- **09.00 uur**. Tussen de blokken zit 147,765 s. De dj neuriet, noemt de tijd en kondigt de nieuwslezer aan. Vanaf 09:00:21 hoor je het NOS Journaal en het weer. Meteen erna komt de tweede Ster-intro.
- **10.00 uur**. De tussenruimte duurt 218,150 s. Het journaal begint om 09:59:49. Na het weer volgt om 10:01:54 de ANWB. Vanaf 10:02:41 praat de dj nog 27 s met de verslaggever.
- **12.00 uur**. Tussen de blokken zit 183,620 s. Tijdens de wissel naar *Spijkers met Koppen* duurt de aankondiging over de NOS-muziek bijna 20 s. De nieuwslezer begint om 12:00:13. Na het verkeer volgt direct een programmajingle van 4,839 s en dan Ster.
- **13.00 uur**. De tussenruimte duurt 191 s. De nieuwslezer begint om 12:59:17. Na het verkeer begint de Ster-gitaar al onder de programmajingle. Midden in de laatste spot valt 1,43 s stilte. Vóór de slotgitaar valt nog eens 1,09 s stilte. Stilte is dus geen betrouwbaar eindsignaal.
- **14.00 uur**. Het eerste blok loopt 31 s door na het hele uur. De streamtekst wisselt om 14:00:04 naar *Dit is Jorien!* tijdens een spot. De presentator komt pas om 14:00:35 aan het woord. Na 185,861 s begint de volgende reeks spots.
- **Halve uren**. Het nieuws begint om 08:33:01 en 09:29:10 zonder omliggende spots. Om 10.30 uur en 11.30 uur speelt er muziek. Om 11:32:03 begint een orkestfragment voor een prijsvraag. Om 12.30 en 13.30 uur gaan gesprekken over politiek en Oekraïne door.
- **Korte pauzes**. Na de Spice Girls praat de dj om 08:55:03 nog 14 s. Na Son Mieux hoor je om 09:16:15 een gezongen opener van 13 s. De programmanaam staat 18,67 s in beeld.

## Welke geluiden werken

De [onafhankelijke golfvormmeting](../tools/survey.py) vergelijkt [korte fragmenten](data/probes.tsv) op 8 kHz mono. De correlatie van opeenvolgende sampleverschillen is 1 bij een exacte herhaling.

| Fragment | Wat je hoort en meet |
|---|---|
| Ster op 2505,84 s | ‘Ster’ tegen een akkoord met 880 en 1766 Hz, een bliep op 1182 Hz en een fluitje rond 1470 Hz. Bij de herhaling op 2780,56 s is de correlatie 0,981 voor de stem en 0,949 voor de laatste 1,24 s. |
| Scheider op 2533,24 s | Toon op 587 Hz met een zwakkere component op 1175 Hz. Over de eerste vier blokken 40 scheiders voor 44 spots. Na de laatste spot ontbreekt de toon. |
| Uitgang op 2635,16 s | Gitaar zonder de Ster-stem. Het venster van 1,88 s vanaf 2635,28 s scoort bij de volgende uitgang 0,942. De gitaar klinkt ook in de intro. Na Kwantum valt tweemaal 0,55 s stilte. |
| NOS op 1012,90 s | Ruis, laag op 62 Hz, een reeks rond 277, 310, 277, 495, 467 en 371 Hz en een aanhoudende 1109 Hz. Rond het hele uur praat de dj door de langere opener. De overgang naar het weer op 1100,20 s keert terug op 2771,68 s. |

De app vergelijkt [frequentiepatronen](data/acoustics.tsv) van 20 ms, elke 10 ms opnieuw. Hij volgt 24 frequentiebanden in zowel de som als het verschil van links en rechts. In de eerste vier blokken scoorde de intro minstens 0,805 en de sterkste andere klank 0,529. Voor de uitgang was dat 0,734 en 0,437. De scheiders haalden minstens 0,708. Deze vier blokken bevatten de gebruikte voorbeelden.

De [spraakmeting](../core/src/speech.cpp) gebruikt de schommelingen in volume en stereobreedte over drie seconden. Bij een score vanaf 1,05 en een programmanaam voldeden 1.872 van 2.495 presentatievensters, 1.071 van 1.232 reclamevensters en 941 van 1.005 nieuwsvensters. Bij muziek waren dat 6 van 7.392. Spraak helpt dus om muziek te behouden. Alleen de specifieke herkenningsgeluiden mogen het reclamefilter activeren.

## De gemiste spot van 10.57 uur

De campagne van Van A naar Beter duurde 30 s. Na 4 s Ster-jingle volgden elf spots van Primera tot Museumkaart. De eerste versie liet bij herhaling 31,574 s van de onderbreking door. Het begin en einde van dezelfde campagne waren eerder op [Radio 538](https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO538.mp3) te horen. De patronen uit die opname op 796,96 en 825,86 s scoorden op NPO 0,736 en 0,790. De aangepaste detector wacht na de campagne 5,2 s op Ster en slaat beide delen samen over. Op dezelfde opname bleef 0 s reclame over. Dit is een regressietest.

De [speellijst](https://www.nporadio2.nl/api/tracks) liet titels tot 161 s overlappen. Ook in de [streamtekst](data/events.tsv) stond Miss Montreal tijdens INXS, de dj en de reclame. Een titel kan een herkenning ondersteunen. De muziekproef laat vermeldingen weg als meer dan de helft van de opgegeven speeltijd uit gesproken tekst, jingles of reclame bestond.

## De Top 2000 heeft geen scheiders

Op eerste kerstdag 2026 hoorde een luisteraar kort voor het nieuws van 09.00 uur reclame. De Ster-jingle en de slotgitaar waren goed herkend. Tussen de spots ontbrak alleen de scheidingstoon die er op 19 en 24 december nog wel was. De speler dacht daardoor na 223 s dat hij de slotgitaar had gemist en ging terug naar de uitzending, terwijl er nog 69 s reclame kwam.

| Van | Tot | Duur | Vorige versie stopte na |
|---|---|---:|---:|
| 06:55:26 | 07:00:19 | 292,5 s | 223,3 s |
| 07:02:20 | 07:06:07 | 227,6 s | 223,4 s |
| 07:55:09 | 08:00:01 | 291,6 s | 223,1 s |
| 08:02:01 | 08:05:48 | 227,5 s | 223,5 s |
| 08:54:59 | 08:59:51 | 292,4 s | 223,6 s |
| 09:02:12 | 09:05:15 | 182,5 s | – |

Dit zijn de grenzen van het filter, gemeten op de audio van de [livespeler](https://www.nporadio2.nl/live). Zolang er in een blok nog geen scheider klonk, wacht de speler nu op de slotgitaar of het nieuws. Blijven die allebei uit, dan stopt hij na 360 s. Bij blokken met scheiders verandert er niets. De [metingen van 08:54 tot 09:07](data/top2000-signals.tsv) zitten in de test.

## Inschakelen tijdens reclame

Na de scheider om 11:07:46 zat 31 s tot de volgende. De standaardbuffer van 12 s kan dan te kort zijn. De [96 kbps-stream](https://icecast.omroep.nl/radio2-sb-mp3) leverde bij twee gelijktijdige starts 22,344 en 21,672 s eerdere audio dan de 192 kbps-stream. De speler gebruikt die seconden uitsluitend voor herkenning. Dezelfde 1,5 s scoorde in beide proeven 0,991. Twee verschillende stukken van een herhalend instrumentaal nummer scoorden 0,893. De app vereist minstens 0,94 en een voorsprong van 0,02 op de tweede overeenkomst.

Bij de twee blokken rond het middaguur heb ik beide streams apart opgenomen. Van 383 starts tijdens reclame misten er 21 de reclame op de hoofdstream alleen. Met de eerdere audio begon de speler bij alle 383 starts met muziek. De tweede spot na het nieuws was een goede proef. De scheiders aan weerszijden van Kwantum lagen 26,007 s uit elkaar.

## Radio 10

De [live mp3](https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3) leverde op 19 december 128 kbps stereo met elke 16.000 bytes ruimte voor een titel. Om 15:29:22 en 15:32:04 kwamen expliciet lege titelvelden binnen. Die ontvangsttijden liggen door de eerste audiopakketten van nieuwe verbindingen dichter bij elkaar dan de geluiden in de opname. Voor de duur gebruik ik de audioklok.

Na *Driver’s Seat* hoor je om 310,64 s twee tonen en daarna de VriendenLoterij. Dezelfde tonen volgen 185,965 s later na de laatste spot van UnitedConsumers. De overeenkomst van het [venster van 0,96 s](data/radio10-acoustics.tsv) is bij de uitgang 0,647 op de bandspectra van de speler. Daarna volgen de zenderjingle, Dennis Ruyer en *Love Is Like Oxygen* van Sweet.

De eerste proef op ditzelfde blok gaf 310,490–496,720 s als grenzen. De eerste schatting van de benodigde muziekduur komt uit de tijd tussen de twee herkenningsgeluiden. Bij inschakelen midden in reclame kunnen de eerdere titel en de begintonen ontbreken.

## De uurwisseling van 16.00 uur

De vier opnamen begonnen rond 15:53:34. De tijden hieronder zijn seconden vanaf het eerste mp3-frame per zender. Ze geven de grenzen van het filter aan, inclusief de marge rond de herkenningsgeluiden. Deze extra meting staat los van de twaalf gelabelde blokken hierboven.

| Zender | Van | Tot | Duur | Gehoord |
|---|---:|---:|---:|---|
| Radio 10 | 128,410 | 434,280 | 305,870 s | Top 4000-jingle, twee tonen, ‘Even over later’ tot Kruidvat |
| Radio 10 | 558,330 | 790,770 | 232,440 s | Na de A76 dezelfde twee tonen, Lidl tot Trekpleister, daarna Dennis Verheugd |
| NPO Radio 5 | 139,300 | 393,090 | 253,790 s | Ster, Preston Palace tot De Luisterlijn, daarna het nieuws |
| NPO Radio 2 | 203,180 | 391,730 | 188,550 s | Vóór het NOS Journaal |
| NPO Radio 2 | 566,740 | 724,280 | 157,540 s | Na het nieuws en verkeer, met Sunweb als laatste spot |

Op Radio 10 zaten tussen de blokken 124,050 s met onder meer nieuws en verkeer. Er kwam geen plaat voorbij. De eerste versie verwachtte daar een muziektitel en miste daardoor het tweede blok. Bij de start daarvan gaf de zender om 16:02:24 en 16:02:25 [twee expliciet lege titels](data/station-events.tsv) door op byte 8.944.000 en 8.960.000. De tonen scoorden 0,661. Lege titels kwamen ook tussen spots voor, soms twee keer achter elkaar.

De speler koppelt de tonen daarom aan een leeg titelveld binnen 2,1 s. Voor een nieuw blok moet er een muziektitel aan voorafgaan of moeten er twee lege velden op één seconde afstand zijn. Een pakket zonder titelgegevens telt niet mee. De tijd tussen de tonen was 305,610 s vóór het nieuws, 232,180 s erna en 185,965 s rond het halve uur. Radio gebruikt die waarden voor de muziekkeuze in de laatste tien minuten van het uur, de eerste tien minuten en de rest van het uur. Dit zijn drie afzonderlijke waarnemingen. Het sluitgeluid bepaalt waar de uitzending verdergaat.

Op Radio 5 volgde na het nieuws *Theater van het Sentiment* met *Mighty Joe* van Shocking Blue. Voor een blok vlak voor het uur gebruikt Radio de gemeten 253,790 s. Op NPO Klassiek liep *Winterdromen* door. Die opname laat zien dat het filter de symfonie ongemoeid liet. Een reclameblok op Klassiek is hiermee nog niet getest.

## Terug naar de presentator na een overgeslagen plaat

Op [Radio 5](https://icecast.omroep.nl/radio5-bb-mp3) hoorde ik na *Heaven Must Be Missing an Angel* het gesprek over Ibiza rond 262,7 s in de opname van 15:06:58. De programmanaam kwam pas bij 269,3 s. Op [NPO Klassiek](https://icecast.omroep.nl/radio4-bb-mp3) begon de toelichting op *De bard* rond 337 s in de opname van 15:24:40. De titel veranderde pas bij 396,7 s. De eerste sterke spraakscores van 1,28 volgden bij respectievelijk 267 en 340 s.

Voor handmatig overslaan op deze twee zenders kijkt Radio bij een programmanaam terug naar het begin van de aaneengesloten spraak. De teruggaande mix begint 5,5 s vóór de eerste sterke score. Op Klassiek mag ook minstens vijf seconden aanhoudende spraak in de laatste minuut van een bevestigde compositie de terugkeer inluiden. De opname van *Winterdromen* liet het omgekeerde zien. Eén titel kan [ruim 43 minuten](https://www.npoklassiek.nl/api/tracks) beslaan, van 15:31:24 tot 16:14:28. Een grens van tien minuten zou dan een geldige eindtijd weggooien.

## Radio 10 in de browser, nacht van 19 op 20 december

De browser kreeg via de publieke stream na 32.768 bytes een gesloten verbinding. Met het open bereik `Range: bytes=0-` bleef de audio doorlopen. Muziektitels kwamen via het [aparte kanaal van Triton](https://help.tritondigital.com/docs/sideband-metadata). De speler plaatst elke titel op de audioklok van die verbinding. De [17 ontvangen titels](data/radio10-sideband.tsv) tonen hoe groot het verschil met de ontvangsttijd kan zijn. Bij *Don’t Fear the Reaper* wees de eerste titel naar 0 s, terwijl al 480.000 bytes (30 s) waren ontvangen.

Om 00:59:18 kwam *What Have I Done to Deserve This* binnen. Op 1.336 s in de eerste nachtopname hoorde ik de begroeting van de nieuwslezer. Om 01:05:11 kwam Douwe Bob binnen op de parallelle verbinding. De dubbeltoon ontbrak rond het nieuws. Rond half twee liep *When Love Takes Over* door. Op 1.476 s in de tweede opname is de zang goed hoorbaar. Geen van beide kloktijden is dus op zichzelf een reclamesignaal.

Op de drie eerder beluisterde reclameblokken maten we aan de randen 1,000 en 0,647, 0,687 en 0,753, 0,661 en 0,744. In de [nachtopnamen en de parallelle controle](data/radio10-night.sha256) kwam geen piek boven 0,35 uit. Zonder de lege ICY-velden gebruikt de speler daarom 0,60 als ondergrens. Hij verwacht een voorgaande muziektitel of een bevestigde uitgang in de laatste drie minuten. Zo valt ook het tweede blok na 124,05 s nieuws en verkeer binnen de marge. Een losse uitgang bij afstemmen midden in de reclame mag geen nieuw blok openen.

In de [browserproef](../desktop/tests/music-titles.mjs) gebruiken de middagopnamen alleen de niet-lege muziektitels op hun oorspronkelijke tijdstippen. De nachtopnamen gebruiken de echte Triton-berichten. Alle drie de gemeten blokken werden overgeslagen en de twee nachtopnamen bleven intact. De drie blokken dienden ook voor de afstelling. Een onafhankelijke meting op een volgend reclameblok blijft nodig.

## Sky Radio en Radio 10 bij het verbinden

Op 20 december gaf [Sky Radio](https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3) om 12.20.55 uur een losse Zonneplan-spot. Het bericht bij de verbinding noemde *Advertisement*, start 0 en duur 20.000 ms. Op 20,035 s begon Ariana Grande. Een tweede verbinding om 12.21.09 uur kreeg meteen datzelfde nummer. Standaard twintig seconden weglaten zou op die tweede verbinding muziek kosten.

Ook Radio 10 gaf om 12.29.29 uur een losse spot van 15 s voor Lidl. Op 15,046 s viel de luisteraar meteen in een lopend reclameblok. De laatste spot, van Evi, eindigde bij de jingle op 114,26 s. Een nieuwe verbinding om 12.31.00 uur kwam midden in hetzelfde blok binnen, nu zonder losse spot. De jingle stond op 23,06 s. De eerste melding van reclame kwam pas binnen na 480.235 bytes, toen de eerste 30 s audio al binnen waren. De speler gebruikt de tijd op de audioklok en kijkt ook terug naar de jingle die al in de buffer zit.

De [Triton-berichten](data/triton-cues.tsv) horen steeds bij dezelfde verbinding als de mp3. De speler gebruikt een losse beginspot alleen als die expliciet is gemeld. Een melding met categorie `COMMERCIAL` kan het gewone reclameblok openen. De duur van een afzonderlijke campagne zegt niets over het einde van dat hele blok. Bij de Sky-proef midden in een blok gaf de parallelle ICY-verbinding de eerste 356 s geen bruikbaar bericht. De andere verbinding had de reclame al op tijdstip nul gemarkeerd. Bij uitval of vertraging van de berichten kan het begin van een spot nog doorkomen.

## De twee identieke jingles van Sky Radio

Een korte reeks heldere synthesizertonen staat aan beide kanten van het blok. De [referentie](data/sky-acoustics.tsv) beslaat 0,8 s vanaf 0,2 s na de inzet. De eerste vier paren hadden scores van 0,452 tot 1,000. De drempel is 0,390. Een muziektitel voor de jingle of een reclamebericht geeft aan dat er een blok begint. De volgende jingle sluit het gewone reclameblok af. Er kan daarna nog een losse spot komen, vlak voor het nieuws.

| [Opname](data/triton.sha256) | Eerste jingle in s | Tweede jingle in s | Wat er te horen is |
|---|---:|---:|---|
| 19 december, 08.16 uur | 496,220 | 856,491 | Veneta tot Hadestown, daarna het weer |
| 19 december, 08.42 uur | 754,865 | 1.126,209 | Batavia Stad tot een supermarktspot, daarna nog Van A naar Beter |
| Dezelfde opname | 2.500,994 | 2.865,884 | Postcode Kanjer tot Senseo, daarna het weer |
| 20 december, 11.51 uur | 267,738 | 633,871 | Zonneplan tot Mercedes, daarna nieuws en weer |
| 20 december, 12.22 uur | 140,740 | 511,980 | Independer tot KPN, daarna verkeersinformatie |
| 20 december, 13.02 uur | 1.304,160 | 1.675,360 | Staatsloterij tot Greetz, daarna verkeersinformatie |
| 20 december, 13.35 uur | 1.092,860 | 1.448,190 | Etos tot Sligro, daarna de stationsnaam en het nieuws |

Voor de eerste vier blokken was de mediaan 365,512 s. Dat is de algemene voorspelling voor de muziekkeuze. De controleopname van 12.22 uur liet zien dat het reclamebericht al vóór de laatste toon kan aankomen. De speler gebruikt dan de vroegste van beide markeringen. Voor de zeven paren Sky-jingles zijn minimum, mediaan en maximum 355,330, 366,133 en 371,344 s. Parallelle opnamen van hetzelfde blok tellen één keer. Losse spots buiten de jingles tellen apart.

De opname van 13.02 uur begon ruim voor het blok van 13.30 uur. Sky markeerde de eigen Disney-actie op 1.264,875 s als reclame. Die duurde 38,883 s en kwam vóór de eerste jingle. Samen met de 27 spots tussen de jingles viel de actie in één onderbreking. De speler kwam terug op 1.675,42 s. De eerste verkeersmelding over de A2 bleef hoorbaar.

### Een losse overheidsspot voor het nieuws

Op 19 december klonk de tweede Sky-jingle op 1.126,209 s. Meteen erna kwam Van A naar Beter. De begintune van de Rijksoverheid scoorde 0,785 op 1.128,94 s en de slottune 0,668 op 1.157,04 s. Een deel van de slottune zit ook in de begintune. Daarom telt een eindtoon pas na vijf seconden. De speler gebruikt dezelfde geluidsfragmenten als bij Radio 2. Zonder bericht over de duur is de gemeten 30 s de schatting.

Op 20 december meldde een luisteraar vlak voor het nieuws van 13.00 uur een spot van NIX18. Sky gaf bij twee nieuwe verbindingen de naam *NIX18 Kerst / Rijksoverheid*, begintijd 12.57.44,745 uur en duur 29,996 s door. De opnamen begonnen om 12.59.32 en 12.59.52 uur. Op beide was de spot al voorbij. De naam en duur komen dus uit de berichten van de zender. Het geluidsvoorbeeld hierboven is de andere campagne.

Een spot kan al beginnen terwijl de speler de tweede Sky-jingle nog herkent. De gemelde duur beschermt ook dat deel van de uitzending. De korte scheidingstonen van 201 ms tellen hierbij niet als losse spots. Bij het verbinden kijkt de speler of de eerste melding inmiddels verlopen is, ook als er eerst een persoonlijke openingsspot klonk. Zo bleef op beide opnamen het nieuws hoorbaar en verdween de sponsorboodschap van 5,751 s na de verkeersinformatie.

Om 14.00 uur kwam bij Sky na de tweede jingle direct de stationsnaam, gevolgd door het nieuws. Op Radio 10 volgde na de tweede jingle wél een losse overheidsspot. Ditmaal ging het om de voorlopige aanslag van de Belastingdienst. Het reclamebericht gaf 509,177 s als begin en 29,996 s als duur. In de audio scoorden de begintune en de slottune respectievelijk 0,570 en 0,564. Met die twee tonen kon de speler ook zonder reclameberichten na de spot terugkeren. Beide zenders gebruiken daarom dezelfde herkenning voor losse spots en elk hun eigen jingles voor het gewone blok.

## Vergelijking

Op 538 volgden na nieuws en weer rond 09.02 uur onder meer Cewe en Albert Heijn. Voor 538 is een eigen herkenningsprofiel nodig.

De [testhandleiding](verification.md) beschrijft de klok, de [metingen](data/signals.tsv), de latere uitzending en de resultaten op de Samsung.
