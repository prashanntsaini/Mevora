#!/data/data/com.termux/files/usr/bin/bash
# Push:             bash termux-push.sh "commit message"
# Push + release:   bash termux-push.sh "commit message" v0.8
set -e
USER="prashanntsaini"
REPO="MyAssistant"
MSG="${1:-update}"
TAG="$2"
pkg install -y git >/dev/null 2>&1 || true
git config --global user.name "$USER"
git config --global user.email "$USER@users.noreply.github.com"
[ -d .git ] || git init -b main
git add .
git commit -m "$MSG" || true
git branch -M main
git remote remove origin 2>/dev/null || true
git remote add origin "https://github.com/$USER/$REPO.git"
echo "Username: $USER  |  Password: apna GitHub TOKEN paste karo (repo + workflow permission)"
git push -u origin main
if [ -n "$TAG" ]; then
  git tag -f "$TAG"
  git push -f origin "$TAG"
  echo "Release build shuru: https://github.com/$USER/$REPO/actions"
fi
