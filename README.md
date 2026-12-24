<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/media/hero-dark.svg">
  <img src="docs/media/hero-light.svg" alt="Tussenplaat. Nederlandse radio, met muziek in plaats van reclame." width="100%">
</picture>

[**Aan de slag**](#aan-de-slag) · [**Hoe het werkt**](#hoe-het-werkt) · [**Handleiding**](docs/handleiding.md) · [**Metingen**](docs/verification.md)

</div>

Tussenplaat is een radio-app met vijf Nederlandse zenders, voor je telefoon, Android Auto en je computer. Begint de reclame, dan hoor je een nummer dat bij de zender past, uit Spotify of uit je eigen map. Dat nummer speelt helemaal uit. Daarna gaat de uitzending verder bij het eerste woord na de reclame.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/media/timeline-dark.svg">
  <img src="docs/media/timeline-light.svg" alt="De zender draait een plaat, reclame, nieuws en een volgende plaat. Jij hoort in plaats van de reclame een heel nummer uit Spotify, en daarna hetzelfde nieuws en dezelfde plaat, iets later." width="100%">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/media/showcase-dark.png">
  <img src="docs/media/showcase-light.png" alt="Tussenplaat in de browser en op een Android-telefoon, terwijl Spotify tijdens de reclame Rockit van Herbie Hancock speelt" width="100%">
</picture>

## Wat je ermee kunt

- **Reclame overslaan** op alle vijf de zenders.
- **Zelf de muziek kiezen.** Koppel Spotify met één knop, of wijs een map aan met mp3, FLAC of WAV.
- **Platen, artiesten en programma's overslaan.** Tussenplaat onthoudt wat je niet meer wilt horen.
- **Luisteren waar je wilt.** Speel af op Google Cast, Sonos en andere speakers in huis, of bedien de zenders vanaf het stuur.
- **In slaap vallen.** De timer draait het geluid langzaam weg, of stopt na het nummer dat nu speelt.

| Zender | Geluid | Reclame | Nieuws en presentatie | Hele programma's |
|---|---|:---:|:---:|:---:|
| NPO Radio 2 | 192 kbps | ✓ | ✓ | ✓ |
| NPO Radio 5 | 192 kbps | ✓ | | ✓ |
| NPO Klassiek | 192 kbps | ✓ | | |
| Radio 10 | 128 kbps | ✓ | | |
| Sky Radio | 128 kbps | ✓ | | |

## Aan de slag

### Android

**[Download Tussenplaat.apk](https://github.com/youpv/tussenplaat/releases/latest/download/Tussenplaat.apk)** (44 MB, voor Android 9 of nieuwer) en open het bestand op je telefoon. Android vraagt eerst of je browser apps mag installeren.

Tik daarna op **Spotify koppelen** onderaan het scherm. Android vraagt om meldingstoegang. Daarmee bedient Tussenplaat de Spotify-app; je meldingen leest hij niet.

> [!NOTE]
> Is de schakelaar voor meldingstoegang grijs? Android blokkeert die bij apps van buiten de Play Store. Open **Instellingen → Apps → Tussenplaat**, tik op de drie puntjes rechtsboven en kies **Beperkte instellingen toestaan**.

### Computer

**[Download Tussenplaat.html](https://github.com/youpv/tussenplaat/releases/latest/download/Tussenplaat.html)** (40 MB) en open het bestand in Chrome, Edge of Firefox. De muziek zit erin, dus je hoeft niets te installeren.

Wil je Spotify erbij? Op Linux bedient Tussenplaat de app van Spotify of [Spotifast](https://github.com/crmne/spotifast). Daarvoor heb je de broncode en de [bouwgereedschappen](docs/handleiding.md#bouwen) nodig:

```sh
make web
desktop/radio --install
```

Start Tussenplaat daarna vanuit je programmamenu en klik op **Spotify koppelen**.

> [!TIP]
> Zet crossfade uit in Spotify. Anders hoor je het begin van het volgende nummer voordat Tussenplaat pauzeert.

## Hoe het werkt

Tussenplaat loopt standaard 12 seconden achter op de zender en luistert vooruit. Reclameblokken beginnen en eindigen met vaste tunes, en die herkent hij aan het geluid. Radio 10 en Sky Radio sturen daarnaast berichten mee over elke spot.

```mermaid
flowchart LR
    zender([Zender]) --> buffer[12 s vooruit<br>luisteren]
    buffer --> tune{Reclame?}
    tune -- nee --> jij([Jij])
    tune -- ja --> kies[Nummer kiezen op stijl,<br>periode, tempo en duur]
    kies -- speelt helemaal uit --> jij
```

Alles gebeurt op je eigen apparaat. Android en de browser draaien dezelfde C++-kern, op je telefoon via JNI en in de browser via WebAssembly. Daardoor kan een test een opgenomen uitzending afspelen met precies de code die jij gebruikt.

Op een opgenomen zaterdag van NPO Radio 2[^meting] was dit het resultaat:

| Reclameblokken gevonden | Reclame gehoord | Nieuws gemist | Nummers afgekapt |
|:---:|:---:|:---:|:---:|
| **12 van 12** | **0 s** van 38 minuten | **0 s** | **0** van 22 |

<details>
<summary><b>Naar welke diensten maakt Tussenplaat verbinding?</b></summary>

<br>

Met de zenders voor geluid, speellijst en programmagids, en met hun servers voor albumhoezen. Tussenplaat heeft geen eigen server, geen account en geen statistieken. Je instellingen, bewaarde nummers en geschiedenis blijven op je apparaat.

</details>

<details>
<summary><b>Speelt Tussenplaat zelf muziek van Spotify af?</b></summary>

<br>

Nee. De Spotify-app speelt het nummer. Tussenplaat start het, volgt de speelduur en pauzeert 3 seconden voor het einde. Zonder Spotify hoor je je eigen bestanden of een van de 13 ingebouwde nummers. Op een speaker in huis kan Spotify niet meespelen.

</details>

<details>
<summary><b>Wat gaat er nog weleens mis?</b></summary>

<br>

Een nieuwe tune of losse spot kan erdoor glippen. Tik dan op **Overslaan**. Zenders passen hun geluid aan, en dan moet de herkenning mee. De [metingen per zender](docs/break-analysis.md) beschrijven wat wel en niet is getest.

</details>

<details>
<summary><b>Komt er een versie voor iPhone?</b></summary>

<br>

Die is er niet. Op Android en Linux bedient Tussenplaat de Spotify-app via de mediabediening van het systeem. iOS geeft apps die toegang niet.

</details>

## Meebouwen

```sh
make test       # de kern: herkenning, muziekkeuze en overgangen
make android    # APK, tests en lint
make web-test   # de webspeler in een echte browser
```

Hulp is welkom, vooral bij nieuwe zenders en gemiste reclame. Begin bij [CONTRIBUTING.md](CONTRIBUTING.md). Hoorde je toch een spot? [Meld welke zender en hoe laat](../../issues/new?template=reclame.yml).

> [!IMPORTANT]
> Zet geen opnamen van uitzendingen in een issue of pull request. Meet de tunes op je eigen computer en deel alleen de meetwaarden, zoals in [`docs/data`](docs/data).

## Licentie en dank

De code valt onder de [MIT-licentie](LICENSE). Je mag haar gebruiken, aanpassen en verder verspreiden.

De ingebouwde muziek is van [Jason Shaw](https://audionautix.com) en [Kevin MacLeod](https://incompetech.com), onder [CC BY 4.0](assets/music/CREDITS.txt). [minimp3](https://github.com/lieff/minimp3) en [dr_libs](https://github.com/mackron/dr_libs) lezen de audiobestanden. [MusicBrainz](https://musicbrainz.org) leverde de namen van bands.

Tussenplaat hoort niet bij de NPO, Talpa, Spotify of een van de zenders. Hun namen staan hier om aan te geven waar je naar luistert.

[^meting]: 5,9 uur op 19 december 2026. De herkenning is afgesteld op de eerste zes blokken. De laatste zes kwamen daarna pas binnen. Nieuwe campagnes en andere dagen kunnen anders uitpakken. Zie de [volledige meting](docs/verification.md).
