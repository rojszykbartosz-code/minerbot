MinerBot - mod Fabric 1.21.4 (klient)

BUDOWANIE (wymagane: JDK 21)
  1. Wejdź do folderu projektu i wygeneruj wrapper:   gradle wrapper --gradle-version 8.12
     (jeśli nie masz gradle: skopiuj gradlew, gradlew.bat i gradle/wrapper/gradle-wrapper.jar
      z dowolnego projektu Fabric, np. szablonu z https://fabricmc.net/develop/template/)
  2. ./gradlew build        (Windows: gradlew.bat build)
  3. Gotowy mod: build/libs/minerbot-1.0.0.jar  (NIE ten z -sources)
  4. Wrzuć do .minecraft/mods razem z Fabric API 1.21.4 i Fabric Loader 0.16+.

UŻYCIE
  Right Shift = menu. Ustaw rudy, odbiorcę, interwał i kliknij Start (menu się zamknie, bot rusza).
  Stop: Right Shift -> Kopanie -> Stop.

USTAWIENIA SERWERA  (plik .minecraft/config/minerbot.json)
  sellCommand   - komenda sprzedaży (domyślnie "sellall", puste = wyłączone)
  checkCommand  - komenda wypłaty czeku, {amount} = kwota (domyślnie "czek {amount}")
  giftCommand   - komenda wysyłki, {player} = odbiorca (domyślnie "gift {player}")
  checkKeyword  - fragment nazwy przedmiotu-czeku w ekwipunku (domyślnie "czek")
  minGift       - minimalne saldo, od którego wysyła gifta
  sellSeconds   - co ile sekund sprzedawać
Saldo jest czytane z linii "Stan konta: ..." na scoreboardzie.

WYLOG PRZY GRACZU
  Zakładka "Gracze": włącznik, suwak zasięgu (5-100 kratek) i lista friends.
  Gdy bot działa (Start) i w zasięgu pojawi się gracz spoza listy friends, mod rozłącza z serwerem.
  Uwaga: klient widzi graczy tylko w obrębie view-distance serwera, więc zasięg ponad ~ 8-12 chunków
  (128-192 kratek) i tak nic nie da. Moduł ma też własny bind (zakładka Moduły).

SPRZEDAŻ (/sklep)
  sellCommand      = "sklep"  - mod wpisuje /sklep, czeka na GUI i klika czerwony blok.
  sellButtonItems  - lista id przedmiotów uznawanych za przycisk (domyślnie redstone_block, red_concrete,
                     red_wool, red_terracotta, red_concrete_powder).
  sellButtonName   - opcjonalnie fragment nazwy przycisku, np. "sprzed".
  Jeśli masz już plik minerbot.json z poprzedniej wersji, usuń go (powstanie nowy) albo zmień sellCommand ręcznie.

MINIMALNY CZEK
  minGift = 1000 - gift idzie dopiero, gdy saldo >= 1000$. Jeśli jest mniej, mod ponawia próbę co minutę.
  Starą wartość w minerbot.json zmień ręcznie na 1000 (albo usuń plik).

GIFT Z TABLICZKĄ
  giftCommand     = "gift" (albo "mail") - sama komenda, bez nicku.
  giftNickInSign  = true - po komendzie mod czeka na okno tabliczki, wpisuje nick odbiorcy i zamyka okno.
  giftSignLine    = 0 - w której linii wpisać nick (0 = pierwsza, 1 = druga...).
