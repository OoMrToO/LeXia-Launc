#!/usr/bin/env bash
KIP=kur bash scripts/olcum/olc.sh
pip install -q websocket-client
python3 scripts/olcum/fragman.py
