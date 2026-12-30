# Последний Бахмут (Last Bahmut)

Кооперативный мод для Minecraft Java 1.21.1. Клиент и выделенный сервер используют один JAR. Игровые правила исполняются на сервере.

## Разработка

Нужны JDK 21 и Git. В Windows из корня репозитория выполняются команды

```powershell
.\gradlew.bat test
.\gradlew.bat build
.\gradlew.bat runClient
.\gradlew.bat runServer
```

Каталоги запуска раздельные. Файл мода появляется в `build/libs`. Перед запуском выделенного сервера прочитайте условия Minecraft EULA и подтвердите их лично, если принимаете.

Основа сборки — [NeoForge MDK](https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle/tree/90b2b51b593c2dd1f03c6267000d2dd9c1f3cf66). Лицензия шаблона в TEMPLATE_LICENSE.txt.
