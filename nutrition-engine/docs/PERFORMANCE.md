# Performance

Measured 31 December 2026 on the development Mac (Apple silicon, 10 cores) with the full core catalogue of 9,566 foods. **No phone was tested.** Expect phones to be slower.

| Measure | JVM 17 | iOS simulator, debug build |
|---|---|---|
| Open the catalogue | about 1 ms | not measured |
| Match one name, median | about 3 ms | about 15 ms |
| Match one name, 95th percentile | about 4 ms | not measured |
| Memory for the word list | about 1.5 MB | not measured |

The first search also loads the word list. File sizes are in [OFFLINE_DATABASE.md](OFFLINE_DATABASE.md).

Run analysis off the main thread. The JVM test fails if the 95th percentile passes 150 ms. To measure again: `gradle jvmTest --tests '*RealCatalogTest*'` and look for the `PERF` line.
