# Line Oversight

Måler internettlinja hjemme, enten du har fiber eller Starlink, viser hvor feilen ligger, og lager en rapport der to linjer kan
sammenlignes. Med Starlink leser appen også antennen. Android-app for telefon og nettbrett.
En utgave for iPhone og iPad er under arbeid, og ligger ikke i App Store ennå.
iOS stopper apper i bakgrunnen, så der går målingen fast bare mens appen er framme. Ellers tas korte stikkprøver når iOS slipper til.

Uavhengig av SpaceX. Starlink er et varemerke for SpaceX.

## Installer

Last ned nyeste APK under [Releases](../../releases/latest), åpne fila på enheten, og tillat installasjon når Android spør.
Etter det oppdaterer du fra info-knappen i appen.
Krever Android 8 eller nyere. I daglig bruk med en ekte antenne. Hver versjon testes i emulator mot en simulert antenne.

## Funksjoner

- **Nå:** ping, ruter, antenne og internett hver for seg, og trafikken gjennom antennen.
- **Brudd:** klokkeslett, varighet og årsak. Antennens egen logg hentes inn, også for tiden appen ikke målte. Eksport til CSV.
- **Antenne:** hindringskart, monteringshjelp, varsler, strøm og dataforbruk.
- **Statistikk:** ping over tid og gjennom døgnet, oppetid dag for dag.
- **Logg:** gi loggen navn, velg fiber eller Starlink og 1, 3 eller 7 døgn og start. Rapporten hentes samme sted, og to linjer kan sammenlignes.
- **Vær:** varselet fra Meteorologisk institutt på Nå. Loggen sier fra når brudd eller lav fart falt sammen med sludd, våt snø, kraftig regn eller sterk vind. Gjelder ikke fiber. Dekker hele verden, i måleenhetene der enheten hører hjemme.
- **Demo:** prøv alt uten antenne.
- **Språk:** norsk og engelsk. Følger enheten til du velger selv under Innstillinger.

Antennen blir bare lest. Målingene blir på enheten. Appen spør GitHub om ny versjon når den åpnes.
Slår du på været, hentes omtrentlig posisjon én gang, rundes av til omtrent én kilometer og sendes til Meteorologisk institutt.

Mer: [personvern](PERSONVERN.md) og [hjelp](SUPPORT.md).

## Slik måles det

Alle målinger bindes til Wi-Fi eller kabel, så mobilnettet aldri skjuler et brudd. Ping er tiden det tar å åpne en
TCP-forbindelse til 1.1.1.1 eller 8.8.8.8, hvert tredje sekund. Et brudd er minst fem sekunder uten svar fra noen av dem.
Tid der enheten sov, regnes som ikke målt.

## Bygging

Krever JDK 17 eller nyere, Android SDK 35 og Gradle 8.14.

```
gradle :core:test
gradle :app:assembleRelease
```

Med en `keystore.properties` i rotmappa (`storeFile`, `storePassword`, `keyAlias`) signeres appen med egen nøkkel.
Oppdateringer må signeres med samme nøkkel. Nøkkelen skal aldri legges i repoet.

iOS-appen ligger i `ios/`, og deler måling og skjermer med Android (`core/src/shared` og `app/src/shared`).
Den krever Mac med Xcode, og bygges i GitHub Actions:

```
xcodebuild build -project ios/xcode/Oversight.xcodeproj -scheme Oversight -destination "generic/platform=iOS" CODE_SIGNING_ALLOWED=NO
```

Merge til `main` tester, signerer og publiserer `v0.2.<byggenummer>` under Releases.

## Rettigheter

© 2026 e-tech75. Alle rettigheter forbeholdt.

Deler av koden bygger på et prosjekt med MIT-lisens. Den lisensen gjelder fortsatt for de delene, se [NOTICE.md](NOTICE.md).
