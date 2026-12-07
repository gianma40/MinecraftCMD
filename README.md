# MinecraftCMD

MinecraftCMD is a lightweight Java-based Minecraft launcher for launching vanilla, modded and custom Minecraft versions, experimenting with historical clients and choosing the Java runtime that suits each one.

> **Current version:** 4.0

<img width="1186" height="768" alt="MinecraftCMD main window" src="https://github.com/user-attachments/assets/4f41de38-ad11-4e95-b3f6-36c6c05237b4" />

## Table of contents

- [Features](#features)
- [Requirements](#requirements)
- [Installation](#installation)
- [Usage](#usage)
- [Java compatibility](#java-compatibility)
- [Custom JAR installation](#custom-jar-installation)
- [Historical Minecraft compatibility](#historical-minecraft-compatibility)
- [Known limitations](#known-limitations)
- [Troubleshooting](#troubleshooting)
- [Experimental and planned work](#experimental-and-planned-work)
- [License and credits](#license-and-credits)

## Features

**Versions**
- Download vanilla and modded versions directly from the launcher, using the Mojang version manifests
- Launch custom Minecraft JAR files (Fabric, Forge, etc.)
- Custom version management through the `versions` directory
- Favourite versions and version sorting
- Version fixer

**Accounts and profiles**
- Microsoft login
- Launcher profiles
- Skin selector (currently partially broken, see [Known limitations](#known-limitations))

**Mods and content**
- Mod manager
- Install modpacks from `.mrpack` files
- Download and update Modrinth content directly from the launcher

**Java and performance**
- Java runtime selection
- RAM allocation slider with an automatic option
- The launcher itself runs on Java 8 or above

**Interface and tools**
- Interface language selection (Italian and English) with a country flag
- Sectioned loading bar (assets, natives, game launch)
- Game log tab
- Automatic update checking

## Requirements

- 64-bit Architecture
- Java 8 or above to run the launcher
- An internet connection to download versions, assets and Modrinth content
- A Microsoft account to use Microsoft login

## Installation

### From Releases archive

1. Download the latest archive from the **Releases** page.
2. Extract it to a folder of your choice.
3. Run `Minecraft-Launcher.exe` (Windows) or start the launcher JAR with Java. (if you want you can try it on linux or macos and write in the issues oage what it does for you) 

## Usage

1. Start the launcher.
2. Sign in with your Microsoft account, or create a profile.
3. Pick a version: download one from the Mojang manifests, or select one from the `versions` directory.
4. Select the Java runtime and set the RAM (manually or with the automatic option).
5. Launch the game. Progress and output are shown in the loading bar and the game log tab.

## Java compatibility

The launcher runs on Java 8 or above and can use different Java environments depending on the client being launched.

- Java 8 (Zulu) was used during development and testing.
- The launcher atuomatically downloads the right runtime for the version

Compatibility varies between Minecraft versions.

## Custom JAR installation

1. Place the client JAR (or a folder containing it) in the `versions` directory.
2. If the JAR is a modified old Minecraft build, its `META-INF` signatures may prevent it from running. Remove `META-INF` from it to make it work.
3. Start the launcher and select the new version. The version fixer can help with versions that do not launch correctly.

Fabric, Forge and similar clients are supported as custom JARs.

## Historical Minecraft compatibility

MinecraftCMD has been tested with Minecraft versions from **rd-132211 through 26.3**. Targeted client families:

- RubyDung
- Minecraft Classic
- Minecraft Indev
- Minecraft Infdev
- Minecraft Alpha
- Minecraft Beta
- Minecraft Release versions
- Custom Minecraft builds

Individual versions may behave differently depending on the Java runtime and the client's entry point.

## Known limitations

- The skin selector is not fully working yet.
- Modified old JARs may fail because of `META-INF` signatures.
- Historical clients may use different entry points; some use applet-based architectures such as `MinecraftApplet`.
- Java compatibility varies between Minecraft versions.
- A player nickname alone does not provide an authenticated Minecraft session. Premium online-mode servers require valid authentication.

## Troubleshooting

**The game does not start**
Try the version fixer. Or write about it in the Issues tab

**A modified JAR fails or reports a signature problem**
remove `META-INF` from the JAR, repack it, then try again.

**The client cannot find its entry point**
Historical clients may use different entry points, including applet-based ones. Check that the JAR is a complete client.

**I cannot join an online-mode server**
Premium servers require a valid authenticated session. A nickname alone is not enough. Use the Microsoft login

**Something went wrong during launch**
Open the game log tab to see the game output.

## Experimental and planned work

The following items are **not** part of the stable feature set.

**Experimental**
- Linux compatibility investigation
- Experimental execution on Linux installed on PS5

**Planned**
- Better support for legacy Minecraft entry points
- Improved handling of historical and modern clients
- Further investigation of authentication and session management

## License and credits

<!-- TODO: add license and credits once verified. -->

*MinecraftCMD is not affiliated with, endorsed by or sponsored by Mojang Studios or Microsoft. Minecraft is a trademark of Mojang Studios.*
