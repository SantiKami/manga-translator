@echo off
where uvw >nul 2>nul || (echo Please install uv first: https://docs.astral.sh/uv/ & pause & exit /b 1)
start "" uvw run --no-project --python 3.12 "%~dp0launcher.py" %*
