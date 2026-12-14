@echo off
cd /d D:/StudyNote/Mian02/backend
set PYTHONPATH=vendor_packages
"C:/Users/29199/.workbuddy/binaries/python/envs/default/Scripts/python.exe" -m uvicorn app.main:app --host 127.0.0.1 --port 8123
