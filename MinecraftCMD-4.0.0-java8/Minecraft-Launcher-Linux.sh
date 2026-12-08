#!/bin/bash
# Forziamo il terminale a spostarsi nella cartella dello script
cd "$(dirname "$(readlink -f "$0")")"

# Avvia la classe Java
java MinecraftCMDLauncherGUI
