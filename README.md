# Starlink Oversight

Android-app for telefon og nettbrett som måler Starlink-linja, viser hvor feilen ligger, og lager en testrapport for en ny antenne.

## Installer

Last ned [Starlink-Oversight-0.1.0.apk](release/Starlink-Oversight-0.1.0.apk) på enheten, åpne fila, og tillat installasjon når Android spør.
Krever Android 8 eller nyere. Testet i emulator mot en simulert antenne, ikke mot en ekte antenne ennå.

## Funksjoner

- **Nå:** ping, ruter, antenne og internett hver for seg, og trafikken gjennom antennen.
- **Brudd:** klokkeslett, varighet og årsak. Antennens egen logg hentes inn, også for tiden appen ikke målte. Eksport til CSV.
- **Antenne:** hindringskart, monteringshjelp, varsler, strøm og dataforbruk.
- **Statistikk:** ping over tid og gjennom døgnet, oppetid dag for dag.
- **Test:** 1, 3 eller 7 døgn med samlet vurdering og rapport.
- **Demo:** prøv alt uten antenne.

Antennen blir bare lest. Målingene blir på enheten.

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

Se [NOTICE.md](NOTICE.md) for tredjepartslisenser.
