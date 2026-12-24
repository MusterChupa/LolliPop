@echo off
setlocal
rem Сборка модов LolliPop. Нужен JDK 21 (java -version должен показать 21).
where java >nul 2>nul || (echo Нет Java 21 в PATH. Установи Temurin 21. & pause & exit /b 1)
if not exist "%~dp0.gradle-dist\gradle-8.12\bin\gradle.bat" (
  echo Качаю Gradle 8.12...
  powershell -NoProfile -Command "New-Item -ItemType Directory -Force '%~dp0.gradle-dist' | Out-Null; Invoke-WebRequest -Uri 'https://services.gradle.org/distributions/gradle-8.12-bin.zip' -OutFile '%~dp0.gradle-dist\g.zip'; Expand-Archive -LiteralPath '%~dp0.gradle-dist\g.zip' -DestinationPath '%~dp0.gradle-dist' -Force; Remove-Item '%~dp0.gradle-dist\g.zip'" || (echo Не скачался Gradle & pause & exit /b 1)
)
call "%~dp0.gradle-dist\gradle-8.12\bin\gradle.bat" build --console=plain
echo.
echo Готовые файлы: mods\<мод>\build\libs\*.jar
pause
