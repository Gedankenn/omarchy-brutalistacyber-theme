#!/bin/bash
set -eu
umask 077
cd "$(dirname "$0")/arquivos"
backup=$(mktemp -d "$HOME/brutalistacyber-backup.XXXXXX")
echo "Backup em $backup"

for f in \
  .config/omarchy/themes/brutalistacyber/colors.toml \
  .config/omarchy/themes/brutalistacyber/backgrounds/brutalistacyber.png \
  .config/omalauncher/widgets/00-brutalistacyber-ops.owl \
  .config/omalauncher/widgets/01-brutalistacyber-ia.owl \
  .config/omalauncher/widgets/02-brutalistacyber-sys.owl \
  .config/omalauncher/widgets/03-brutalistacyber-deck.owl \
  .config/omalauncher/style/style.toml \
  .config/omalauncher/home/layout.toml; do
  if [ -e "$HOME/$f" ]; then
    mkdir -p "$backup/$(dirname "$f")"
    cp -p "$HOME/$f" "$backup/$f"
  fi
  install -Dm600 "$f" "$HOME/$f"
done

for f in \
  .local/lib/brutalistacyber/eng.py \
  .local/lib/brutalistacyber/painel.py \
  .local/lib/brutalistacyber/uso.py; do
  if [ -e "$HOME/$f" ]; then
    mkdir -p "$backup/$(dirname "$f")"
    cp -p "$HOME/$f" "$backup/$f"
  fi
  install -Dm700 "$f" "$HOME/$f"
done

echo "Brutalistacyber instalado."
