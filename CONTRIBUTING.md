# Meebouwen aan Tussenplaat

Bugmeldingen, nieuwe zenders en verbeteringen zijn welkom, in het Nederlands of het Engels.

## Reclame gehoord?

Meld de zender en het tijdstip via het [formulier](../../issues/new?template=reclame.yml). Het tijdstip is het belangrijkst: daarmee is het blok terug te vinden.

## Code wijzigen

1. Installeer de [bouwgereedschappen](docs/handleiding.md#bouwen).
2. Maak een branch en draai de tests van het deel dat je wijzigt.
3. Open een pull request. Schrijf erbij wat je merkt van de wijziging en hoe je dat hebt gecontroleerd.

| Je wijzigt | Draai |
|---|---|
| `core/` | `make test`, `make android` en `make web-test` |
| `android/` | `make android` |
| `desktop/` | `make web-test`, en `make spotify-test` op Linux |

De kern in `core/` is C++20 en draait op Android en in de browser. Een wijziging daar raakt dus beide.

Voor `make web-test` en `make spotify-test` heb je [Playwright en axe-core](docs/verification.md#windows-en-ubuntu-via-de-browser) nodig.

## Een zender toevoegen

Je neemt de zender een paar uur op, noteert waar de reclame begint en eindigt, en meet de tunes. De [handleiding](docs/handleiding.md#een-zender-toevoegen) wijst de bestanden aan en de [meetmethode](docs/break-analysis.md) laat zien hoe dat bij de eerste zenders ging.

Zet geen opnamen van uitzendingen in een issue of pull request, ook geen korte. Deel alleen de meetwaarden, zoals in [`docs/data`](docs/data).

## Licentie

Je bijdrage valt onder de [MIT-licentie](LICENSE) van het project.
