# Библиотека по скальпингу и техническому анализу

Подборка бесплатных материалов и открытых исходников. Пиратские копии платных книг в репозиторий не добавляются.

## Бесплатные материалы
1. **ZT Forex Trader — бесплатные авторские PDF:** https://ztforextrader.com/books
   - Chart Patterns, Candlestick Patterns & Setups, Technical Analysis.
2. **PineTrader Handbook:** https://pinetrading.net/handbook/
   - Свечные модели, графические фигуры, Fibonacci, SMC/FVG, риск-менеджмент и примеры.
3. **Huntraders — бесплатные электронные книги:** https://huntraders.com/books
   - В том числе руководство по 31 графической формации.
4. **BabyPips — School of Pipsology:** https://www.babypips.com/learn/forex
   - Бесплатный курс по Forex, валютным парам, свечам, трендам и рискам.

## Открытые проекты
- https://github.com/luciferalive/FX-Signal-Desk — фигуры, уровни, FVG, ICT-сетапы и backtest.
- https://github.com/PavloICSA/TraderAssistant — свечные паттерны, индикаторы, multi-timeframe confluence и ранжирование.
- https://github.com/Osowomuabe/CandleStick-Forex-Scalper — пример CNN на изображениях свечей; не переносить без исправления методики тестирования.
- https://github.com/abdullahhalis/OverlAI — Android MediaProjection, OCR и плавающий интерфейс.

## Переносимые улучшения
- Локальная проверка свечей и фигур до обращения к DeepSeek.
- Молот, падающая звезда, доджи, поглощение, утренняя/вечерняя звезда.
- Двойная вершина/дно, уровни поддержки/сопротивления и пробой.
- Согласование направления с трендом.
- Ручная обратная связь по исходу сигнала; вес фигур меняется только после накопления примеров.

## Ограничения
Распознавание фигур по пикселям — предварительная эвристика, а не восстановление настоящих OHLC. Нужны тесты на сохранённых скриншотах и отдельная проверка на истории без утечки будущих свечей.
