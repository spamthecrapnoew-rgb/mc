PerfHUD for Minecraft 1.21.11 (Fabric), for use in Lunar Client

BUILD (option A, nothing to install)
1. Make a new repository on github.com and upload everything in this folder,
   including the hidden .github folder, to the top level of the repository.
2. Open the Actions tab, wait for "build" to finish, download "perfhud-jar".
3. Unzip it. Use perfhud-1.0.0.jar.

BUILD (option B, on your PC)
Install JDK 21 and Gradle 9.2+, run "gradle build" here. Jar is in build/libs.

INSTALL (Modrinth App)
New instance: 1.21.11, Fabric. Add Fabric API, then add the jar from file.
Press Right Shift in game.

PUBLISH ON MODRINTH
Create project > type Mod. Paste MODRINTH.md as the description, upload the icon
(src/main/resources/assets/perfhud/icon.png), pick MIT, set client-side.
Upload the jar as a version: Fabric, 1.21.11, Fabric API as a required dependency.
Test it in game first, add a screenshot, then submit for review.
