#!/usr/bin/env bash
# Serwer OpenSSH na maszynie testowej: port 2222, użytkownik „tester” z hasłem z pierwszego argumentu.
set -e
sudo apt-get update -q >/dev/null
sudo apt-get install -y -q openssh-server tmux >/dev/null
sudo useradd -m -s /bin/bash tester
echo "tester:$1" | sudo chpasswd
sudo mkdir -p /run/sshd
sudo /usr/sbin/sshd -p 2222 -o PasswordAuthentication=yes -o KbdInteractiveAuthentication=no -o UsePAM=no -o MaxAuthTries=8
