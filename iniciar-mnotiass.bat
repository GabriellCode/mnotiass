@echo off
setlocal enabledelayedexpansion
chcp 65001 >nul
title MNotiAss - Inicializador Automatico

set "ROOT_DIR=%~dp0"
if "%ROOT_DIR:~-1%"=="\" set "ROOT_DIR=%ROOT_DIR:~0,-1%"

set "FRONTEND_PORT=3000"
set "BACKEND_PORT=8080"

echo ============================================================
echo   MNotiAss - Motor de Notificacoes Assincronas
echo ============================================================
echo.

:: Modo Docker opcional: execute "iniciar-mnotiass.bat docker"
if /I "%~1"=="docker" (
    echo [Docker] Verificando daemon do Docker...
    docker info >nul 2>&1
    if errorlevel 1 (
        echo [ERRO] Docker Desktop nao esta em execucao. Abra o Docker Desktop e tente novamente.
        pause
        exit /b 1
    )
    echo [Docker] Subindo Postgres, RabbitMQ, Backend e Frontend...
    pushd "%ROOT_DIR%"
    docker compose up --build -d
    if errorlevel 1 (
        popd
        echo [ERRO] Falha ao iniciar containers Docker.
        pause
        exit /b 1
    )
    popd
    echo [OK] Containers iniciados! Abrindo http://localhost:3000 ...
    start "" "http://localhost:3000"
    exit /b 0
)

:: 1. Verifica Java e Node
where java >nul 2>&1
if errorlevel 1 (
    echo [ERRO] Java nao encontrado no PATH. Instale o JDK 21+ e tente novamente.
    pause
    exit /b 1
)

where node >nul 2>&1
if errorlevel 1 (
    echo [ERRO] Node.js nao encontrado no PATH. Instale o Node.js 20+ e tente novamente.
    pause
    exit /b 1
)

:: 2. Verifica se a porta 8080 ja esta em uso; se estiver, usa 8085 automaticamente
netstat -ano | findstr /R /C:":8080 .*LISTENING" >nul 2>&1
if not errorlevel 1 (
    echo [AVISO] Porta 8080 ja esta em uso. Selecionando porta alternativa 8085 para o Backend.
    set "BACKEND_PORT=8085"
)

:: 3. Compila o JAR do backend caso ainda nao exista
set "JAR_PATH=%ROOT_DIR%\backend\target\notification-engine-1.0.0.jar"
if not exist "%JAR_PATH%" (
    echo [1/4] JAR do backend nao encontrado. Compilando com Maven...
    pushd "%ROOT_DIR%\backend"
    call mvn package -DskipTests -B
    if errorlevel 1 (
        popd
        echo [ERRO] Falha ao compilar o backend Java Spring Boot.
        pause
        exit /b 1
    )
    popd
) else (
    echo [1/4] JAR do backend localizado.
)

:: 4. Instala dependencias do frontend Node caso node_modules nao exista
if not exist "%ROOT_DIR%\frontend\node_modules" (
    echo [2/4] Instalando dependencias do frontend Node.js...
    pushd "%ROOT_DIR%\frontend"
    call npm.cmd install --no-audit --no-fund
    if errorlevel 1 (
        popd
        echo [ERRO] Falha ao instalar dependencias do frontend.
        pause
        exit /b 1
    )
    popd
) else (
    echo [2/4] Dependencias do frontend ja instaladas.
)

:: 5. Inicia o Backend Spring Boot em nova janela
echo [3/4] Iniciando Backend Spring Boot na porta %BACKEND_PORT% (perfil local)...
start "MNotiAss - Backend (Porta %BACKEND_PORT%)" /D "%ROOT_DIR%\backend" cmd /k "set SERVER_PORT=%BACKEND_PORT%&& set SPRING_PROFILES_ACTIVE=local&& set APP_QUEUE_CAPACITY=150000&& set APP_QUEUE_WORKERS=32&& java -Xms256m -Xmx1024m -jar target\notification-engine-1.0.0.jar"

:: 6. Inicia o Frontend Node.js em nova janela
echo [4/4] Iniciando Frontend Node.js na porta %FRONTEND_PORT%...
start "MNotiAss - Frontend (Porta %FRONTEND_PORT%)" /D "%ROOT_DIR%\frontend" cmd /k "set PORT=%FRONTEND_PORT%&& set BACKEND_URL=http://127.0.0.1:%BACKEND_PORT%&& node server.js"

:: 7. Aguarda backend e frontend ficarem disponiveis antes de abrir o navegador
echo.
echo Aguardando o servidor inicializar...
set "READY=0"
for /L %%i in (1,1,30) do (
    if "!READY!"=="0" (
        powershell -NoProfile -Command "try { $b = Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 'http://127.0.0.1:%BACKEND_PORT%/actuator/health'; $f = Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 'http://127.0.0.1:%FRONTEND_PORT%/health'; if ($b.StatusCode -eq 200 -and $f.StatusCode -eq 200) { exit 0 } else { exit 1 } } catch { exit 1 }" >nul 2>&1
        if not errorlevel 1 (
            set "READY=1"
        ) else (
            timeout /t 1 /nobreak >nul
        )
    )
)

echo.
if "%READY%"=="1" (
    echo [OK] Aplicacao online!
    echo      Frontend: http://localhost:%FRONTEND_PORT%
    echo      Backend:  http://localhost:%BACKEND_PORT%
    echo.
    echo      Contas padrao:
    echo        admin    / Admin@123  (ADMIN)
    echo        operador / Oper@123   (OPERATOR)
    echo        cliente1 / Cli1@123   (USER)
    echo        cliente2 / Cli2@123   (USER)
    echo.
    echo Abrindo o navegador...
    start "" "http://localhost:%FRONTEND_PORT%"
) else (
    echo [AVISO] O backend ainda esta inicializando.
    echo         Verifique a janela "MNotiAss - Backend" e acesse http://localhost:%FRONTEND_PORT%
)

echo.
echo Para encerrar, feche as janelas "MNotiAss - Backend" e "MNotiAss - Frontend".
timeout /t 4 /nobreak >nul
exit /b 0
