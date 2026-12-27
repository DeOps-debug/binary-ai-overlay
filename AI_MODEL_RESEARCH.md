# Research: chart vision and automatic learning for BINARY AI OVERLAY

Research date: 2026-12-27.

## Best matching open projects reviewed

### 1. FODUU YOLOv8 stock chart pattern detector
- Model: https://huggingface.co/foduucom/stockmarket-pattern-detection-yolov8
- GitHub example: https://github.com/foduucom/Stockmarket-pattern-detection
- Classes: Head & Shoulders top/bottom, M_Head, StockLine, Triangle, W_Bottom.
- Model card says 9,000 training and 800 validation images; self-reported mAP@0.5 is 0.614 on the current card. Another README statement claims 0.932, so the numbers are inconsistent and should not be treated as independently verified.
- The model is not deployed by Hugging Face Inference Providers. It needs its own Python/PyTorch inference service or conversion for Android.
- The model uses AGPL-3.0 licensing. Do not silently bundle its weights in our APK or copy its implementation until distribution and source obligations are handled.

### 2. ChartSense (MIT)
- https://github.com/Harsh-617/ChartSense
- Screenshot-first image model, ResNet18 + dual heads for pattern and direction, Grad-CAM visualization, FastAPI inference, synthetic chart generator.
- Useful ideas: ROI, image-based inference, Grad-CAM overlays, synthetic data generation, separate pattern and direction heads.
- Its README reports ~41.7% direction validation accuracy after fine-tuning on 300 real charts. This is not a dependable entry-signal model yet. Synthetic near-100% results are not evidence of live-market accuracy.

### 3. Vision Market Structure Analyzer (MIT)
- https://github.com/Rudra-kakade/vision-market-structure-analyzer
- Screenshot-only extraction of HH/HL/LH/LL market structure, support/resistance and ZigZag shifts.
- Useful as a second independent structure detector; its Python GUI pipeline is not Android-ready as-is.

### 4. Candlestick Chart Matcher
- https://github.com/Daoud-Daoud/candlestick-chart-matcher
- Finds historical chart sequences visually similar to a screenshot and compares what followed them.
- Useful concept for a historical analog search, but its README says the matching normalization is basic and its examples prefer clean candles without overlays.

### 5. TradingView YOLO extension
- https://github.com/SyedAbdullahh/Stock-Chart-Pattern-Detection-Using-YOLOv8
- Captures a chart, sends it to a FastAPI/Hugging Face model service and displays annotated output.
- Good architecture reference for returning a marked-up image, but it is a browser extension and does not provide a production-ready Android backend.

### 6. FinRL (MIT)
- https://github.com/AI4Finance-Foundation/FinRL
- Strong research framework for data-driven reinforcement learning and backtesting, but it consumes structured market data, not Pocket Option screenshots. It is not a drop-in chart vision model.

## Architecture selected for the next stage

1. Keep the existing DeepSeek vision call as a reasoning/checking layer, not the sole detector.
2. Keep local candle extraction as a fast first pass.
3. Render the extracted candles, swing path, support/resistance and candidate marker on a copy of the chart screenshot so the user can inspect what the program actually saw.
4. Add an on-device online learner which updates after the selected expiry by comparing the entry candle close with the chart's later close. This avoids manual Win/Loss taps.
5. The automatic label is only a price-direction proxy. It cannot guarantee the broker's exact binary-option settlement because payout rules, spread, expiry tick and platform execution may differ.
6. Only expose an empirical calibrated percentage after at least 30 labelled outcomes with both wins and losses. Before that, show that the model is still collecting data.
7. For a genuine visual neural detector, evaluate a separately hosted or Android-converted YOLO/ResNet model on Pocket Option screenshots. Do not connect a public endpoint blindly: the FODUU model is not hosted by Inference Providers and the ChartSense direction result on real charts is weak.

## Critical validation
- Save opt-in test screenshots with pair/timeframe metadata.
- Evaluate by chronological split and walk-forward testing, never random image split alone.
- Keep a holdout set from different days and chart themes.
- Report precision, recall, Brier score, calibration curve, win rate after payout/expiry rules, and sample count.
- Never call raw model confidence a win probability.
