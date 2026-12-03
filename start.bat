@echo off
echo ========================================================
echo Starting OperationsPilot Platform (Backend + Frontend)
echo ========================================================
echo.

cd /d "%~dp0"

echo [1/3] Launching Spring Boot Backend on http://localhost:8080 ...
start "OperationsPilot Backend" cmd /k "cd /d "%~dp0backend" && .\mvnw.cmd spring-boot:run"

echo [2/3] Launching Vite React Frontend on http://localhost:5173 ...
start "OperationsPilot Frontend" cmd /k "cd /d "%~dp0frontend" && npm.cmd run dev"

echo [3/3] Waiting for initialization and opening OperationsPilot in browser...
timeout /t 5 /nobreak >nul
start http://localhost:5173

echo.
echo ========================================================
echo OperationsPilot is running!
echo   Frontend UI:  http://localhost:5173
echo   Backend API:  http://localhost:8080
echo   Swagger Docs: http://localhost:8080/swagger-ui.html
echo ========================================================
echo.
