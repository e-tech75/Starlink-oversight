# Notater for Claude

Android-app (Kotlin, Jetpack Compose) for telefon og nettbrett. Samme oppsett som de andre appene til e-tech75, men med
ett offentlig repo for både kode og releases.

- `applicationId` er `no.oversight.starlink` og må aldri endres, ellers mister brukerne oppdateringer.
- Appen heter Line Oversight. Repoet, `applicationId` og APK-filnavnet `Starlink-Oversight-<versjon>.apk` beholder det gamle
  navnet: installerte versjoner henter oppdateringer under det.
- Signering: alias `oversight`, secrets `SIGNING_KEYSTORE_B64` og `SIGNING_PASSWORD`. Bare navnene skrives ned, aldri verdiene.
- Versjon: `versionCode` = `github.run_number`, `versionName` = `0.2.<nr>`. Endres workflow-navnet eller fila,
  begynner nummeret på nytt og oppdateringer slutter å virke.
- Selvoppdatering: `Updater.kt` leser siste release i dette repoet.
- `core/` er ren Kotlin med protokoll, målemotor og vurdering. `:core:fakeDish` er antennen CI tester mot.
- iOS-appen (`ios/`) bygges av de samme filene som Android: `core/src/shared` og `app/src/shared`. Der kan ikke Java eller Android
  brukes. Det plattformen må gi selv, ligger i `Platform.kt`, `Met.kt` og `Net.kt`, med samme navn på begge sider.
- iOS måler fast bare mens appen er framme (`BACKGROUND = false`). Ellers kjører `Checks.kt` korte stikkprøver når iOS vekker appen.
  Nye databasetabeller legges i `upgrade()` i `Db.kt`, som begge bruker.
- iOS-koden kan kompileres på Linux med `gradle -Pios -Pkotlin.native.enableKlibsCrossCompilation=true :ios:compileKotlinIosArm64`.
  Test og bygg går på Mac i workflowen «iOS».
- TestFlight: jobben `testflight` i «iOS» startes for hånd på `main`. Secrets: `APPSTORE_KEY_P8`, `APPSTORE_KEY_ID`, `APPSTORE_ISSUER_ID`
  og `APPLE_TEAM_ID`. Bare navnene skrives ned. Byggenummeret er `github.run_number`, så workflowen må ikke bytte navn eller fil.
- `PERSONVERN.md` og `SUPPORT.md` er adressene App Store peker til. De må ikke flyttes, og må endres når appen kobler seg til noe nytt.
- Skjermbilder til App Store: workflowen «Butikkbilder» startes for hånd. De ligger som base64 i jobbloggen.
- Emulatortesten kjører på telefon og nettbrett. Skjermbildene ligger som base64 i jobbloggen.
- Serienummer og posisjon leses bevisst ikke fra antennen. Været bruker omtrentlig posisjon fra enheten, avrundet til to desimaler,
  og bare når brukeren har slått det på. api.met.no krever egen User-Agent, og at `Expires` følges.
- Actions i workflowen er låst til commit, med versjonen som kommentar. Behold det når de oppdateres: release-jobben har nøkkelen.
- Appen er på norsk og engelsk. All tekst skrives med `tr("norsk", "english")`. Det som lagres eller vises igjen senere, bruker
  `"norsk" en "english"` (`Words`). Emulatortesten leter etter norske ord på de engelske skjermene.

## Arbeidsflyt
1. Jobb på branch `claude/<tema>`, push, la CI teste.
2. PR med kort norsk tittel. Tittelen blir release-notatet.
   Har PR-en bare én commit, bruker GitHub commit-tittelen ved squash, så den må være like god.
3. Eieren merger. Bare `main` publiserer.
4. Skriv aldri `[skip ci]` i en commit. Ved squash havner alle meldingene i merge-commiten, og da stopper releasen.
   Uteblir en release, kan den startes for hånd: Actions, Android, Run workflow på `main`.

Svar og brukerrettet tekst på norsk.
