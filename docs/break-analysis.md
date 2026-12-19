# Reclame op NPO Radio 2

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

## Inschakelen tijdens reclame

Na de scheider om 11:07:46 zat 31 s tot de volgende. De standaardbuffer van 12 s kan dan te kort zijn. De [96 kbps-stream](https://icecast.omroep.nl/radio2-sb-mp3) leverde bij twee gelijktijdige starts 22,344 en 21,672 s eerdere audio dan de 192 kbps-stream. De speler gebruikt die seconden uitsluitend voor herkenning. Dezelfde 1,5 s scoorde in beide proeven 0,991. Twee verschillende stukken van een herhalend instrumentaal nummer scoorden 0,893. De app vereist minstens 0,94 en een voorsprong van 0,02 op de tweede overeenkomst.

Bij de twee blokken rond het middaguur heb ik beide streams apart opgenomen. Van 383 starts tijdens reclame misten er 21 de reclame op de hoofdstream alleen. Met de eerdere audio begon de speler bij alle 383 starts met muziek. De tweede spot na het nieuws was een goede proef. De scheiders aan weerszijden van Kwantum lagen 26,007 s uit elkaar.

## Vergelijking

Ook [Sky Radio](https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3) en 538 gaven de spots door. De synthjingle van Sky vóór Veneta om 08:24:37 keerde na Hadestown om 08:30:38 terug (0,914 over 0,8 s). Op 538 volgden na nieuws en weer rond 09:02:48 onder meer Cewe en Albert Heijn. Beide zenders hebben eigen herkenningsgeluiden nodig.

De [testhandleiding](verification.md) beschrijft de klok, de [metingen](data/signals.tsv), de latere uitzending en de resultaten op de Samsung.
