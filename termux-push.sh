#!/data/data/com.termux/files/usr/bin/bash
# Run inside the MyAssistant folder:  bash termux-push.sh
set -e
USER="prashanntsaini"
REPO="MyAssistant"
pkg install -y git >/dev/null 2>&1 || true
git config --global user.name "$USER"
git config --global user.email "$USER@users.noreply.github.com"
[ -d .git ] || git init -b main
git add .
git commit -m "MyAssistant phase 6" || true
git branch -M main
git remote remove origin 2>/dev/null || true
git remote add origin "https://github.com/$USER/$REPO.git"
echo "Username: $USER  |  Password: apna GitHub TOKEN paste karo (repo + workflow permission)"
git push -u origin main
