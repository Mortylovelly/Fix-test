# Optimization Fix

**Optimization Fix** — отдельный memory-focused мод для **Minecraft 1.20.1 / Fabric / Java 17**.

- Mod ID: `optimizationfix`
- Display name: `Optimization Fix`
- Repository: https://github.com/Mortylovelly/Fix-test
- Build target: Fabric Loader 0.19.5, Fabric API 0.92.12+1.20.1
- Yarn: 1.20.1+build.10, Java 17, Gradle 8.12

## Реализовано в 0.1.0

### Дедупликация одинаковых NBT String values и ключей NBT Compound

- При создании `NbtString` мод ищет уже существующий неизменяемый NBT-объект с тем же текстом и возвращает его повторно.
- Перед добавлением ключа в `NbtCompound` мод ищет равную строку и повторно использует её экземпляр.
- Сравнение выполняется по полному содержимому, а не только по `hashCode`.

Защита кэшей:
- на каждый тип NBT используется отдельный Guava cache с лимитом 4,096 хэш-записей по умолчанию;
- каждый hash сохраняет только одну слабую ссылку;
- при коллизии разных строк кандидат пропускается, разные значения никогда не объединяются;
- длинные строки и пустые значения не индексируются;
- значение доступно для сборки мусора, когда на него больше не ссылаются данные игры;
- вытеснение записи влияет лишь на частоту дедупликации, не на корректность.

### Экспериментальная компактная карта NBT

Опция `experimental.compact_compound_maps=false` меняет backing map новых `NbtCompound` на fastutil open-addressing map с маленькой начальной ёмкостью. Она выключена по умолчанию: хотя Map-контракт сохраняется, порядок обхода может отличаться. Включать только после отдельного теста на копии мира и полной сборке.

## Конфигурация

Файл: `config/optimizationfix.properties`

```properties
nbt.deduplicate_strings=true
nbt.deduplicate_compound_keys=true
experimental.compact_compound_maps=false
interner.max_entries_per_type=4096
interner.max_string_length=128
```

Команды (уровень прав 2):
- `/optimizationfix stats` — показывает количество повторных использований, индексаций, пропусков, коллизий и очищенных слабых ссылок.
- `/optimizationfix reload` — перечитывает конфигурацию и пересоздаёт ограниченные кэши.

Счётчики подтверждают, что дедупликация работает, но **не являются точным измерением сэкономленных MiB**. Реальная экономия зависит от NBT-данных сборки и должна измеряться в игре.

## Проверка пересечений с модпаком

Сверен последний сохранённый список из 145 файлов от **22 ноября 2026 года**. В нём уже присутствуют FerriteCore 6.0.1, ModernFix 5.25.2, MemoryLeakFix 1.1.5, BadOptimizations 2.4.1, Lithium, C2ME, Noisium, ServerCore, VMP, Krypton, Alternate Current, Distant Horizons, Sodium/Iris, Big Globe, Create, entity mods, worldgen mods и YUNG's structures.

В проверенных исходниках ModernFix найдены отдельные оптимизации статических NBT-данных BlockStateData/Patchouli, но не общий interner всех runtime `NbtString` и ключей `NbtCompound`. FerriteCore оптимизирует ряд других структур и сценарий chunk NBT; повторять их код в этом моде не нужно.

Инвентарь от 22 ноября — датированный снимок, а не live-скан папки `mods` на сегодняшний день. Другие оптимизации оставлены отдельным модам. Optimization Fix не меняет worldgen, рендер, спавн сущностей, скорость тиков, дистанцию прорисовки и правила игры.

## Статус

- Исходная реализация 0.1.0 добавлена.
- Unit tests проверяют повторное использование, hash collisions и лимит длины.
- GitHub Actions должен подтвердить компиляцию и тесты.
- Runtime-тест на полном модпаке ещё не выполнен.
- Не включать `experimental.compact_compound_maps` до теста на резервной копии мира.
