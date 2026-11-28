# Optimization Fix

**Optimization Fix** — отдельный memory-focused мод для **Minecraft 1.20.1 / Fabric / Java 17**.

- Mod ID: `optimizationfix`
- Display name: `Optimization Fix`
- Repository: https://github.com/Mortylovelly/Fix-test
- Build target: Fabric Loader 0.19.5, Fabric API 0.92.12+1.20.1
- Yarn: 1.20.1+build.10, Java 17, Gradle 8.12

## Реализовано в 0.1.0

### 1. Дедупликация одинаковых NBT String values

При создании `NbtString` мод ищет уже существующий неизменяемый NBT-объект с тем же текстом и возвращает его повторно. Это может сократить число одинаковых объектов NBT и строковых значений, живущих одновременно в памяти.

### 2. Дедупликация ключей NBT Compound

Перед добавлением ключа в `NbtCompound` выполняется поиск равной строки и повторное использование живого экземпляра. Содержимое ключа не меняется; карта NBT продолжает сравнивать ключи по содержимому.

### Защита кэшей

- кэш ограничен по количеству hash buckets;
- в каждом hash bucket хранится максимум заданное число кандидатов;
- значения хранятся через `WeakReference`, чтобы кэш не удерживал сами строки, NBT-объекты, данные мира или игроков;
- сравнение всегда выполняется по полному содержимому, поэтому совпадение hashCode не объединяет разные строки;
- длинные строки и пустые значения пропускаются;
- вытеснение любой записи влияет только на эффективность дедупликации, а не на корректность данных.

### Экспериментальная компактная карта NBT

Опция `experimental.compact_compound_maps=false` меняет backing map новых `NbtCompound` на fastutil open-addressing map с маленькой начальной ёмкостью. Она выключена по умолчанию: хотя Map-контракт сохраняется, порядок обхода может отличаться. Включать только после отдельного теста на копии мира и полной сборке.

## Конфигурация

Файл: `config/optimizationfix.properties`

```properties
nbt.deduplicate_strings=true
nbt.deduplicate_compound_keys=true
experimental.compact_compound_maps=false
interner.max_hash_buckets=8192
interner.max_collision_bucket_size=4
interner.max_string_length=128
```

Команды (уровень прав 2):
- `/optimizationfix stats` — показывает количество повторных использований, индексаций, пропусков и очищенных слабых ссылок.
- `/optimizationfix reload` — перечитывает конфигурацию и пересоздаёт ограниченные кэши.

Счётчики подтверждают, что дедупликация работает, но **не являются точным измерением сэкономленных MiB**. Реальная экономия зависит от NBT-данных сборки и должна измеряться в игре.

## Проверка пересечений с модпаком

Сверен последний сохранённый список из 145 файлов от **22 ноября 2026 года**. В нём уже присутствуют:
- FerriteCore 6.0.1
- ModernFix 5.25.2
- MemoryLeakFix 1.1.5
- BadOptimizations 2.4.1
- Lithium 0.11.4
- C2ME alpha.11.18
- Noisium 2.3.0
- ServerCore 1.5.2
- VMP beta.7.102
- Krypton 0.2.3
- Alternate Current 1.9.0
- Distant Horizons 3.2.0-b
- Sodium 0.5.13 + Iris 1.7.6
- Big Globe 5.3.2, Create, entity mods, worldgen mods и YUNG's structures

В проверенных исходниках ModernFix найдены отдельные оптимизации статических NBT-данных BlockStateData/Patchouli, но не общий interner всех runtime `NbtString` и ключей `NbtCompound`. FerriteCore оптимизирует ряд других структур и сценарий chunk NBT; повторять их код в этом моде не нужно.

Инвентарь от 22 ноября — датированный снимок, а не live-скан папки `mods` на сегодняшний день. Все прочие оптимизации оставлены отдельным модам. Optimization Fix не меняет worldgen, рендер, спавн сущностей, скорость тиков, дистанцию прорисовки и правила игры.

## Статус

- Исходная реализация 0.1.0 добавлена.
- Unit tests проверяют повторное использование, hash collisions и лимит длины.
- GitHub Actions должен подтвердить компиляцию и тесты.
- Runtime-тест на полном модпаке ещё не выполнен.
- Не включать `experimental.compact_compound_maps` до теста на резервной копии мира.
