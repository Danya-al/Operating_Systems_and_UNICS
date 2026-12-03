# ОС-лаба 3. Модуль ядра Linux и работа с `/proc`

Модуль `tsulab` создаёт файл `/proc/tsulab` с числом полных секунд, прошедших с момента загрузки модуля. При повторной загрузке отсчёт начинается заново.

## Сборка

Нужны Linux 5.6 или новее с поддержкой модулей и procfs, инструменты сборки и подготовленные файлы сборки для запущенного ядра. По умолчанию `Makefile` передаёт kbuild каталог `/lib/modules/$(uname -r)/build`. Команды выполняются из папки `os_lab_3`. [Документация kbuild](https://docs.kernel.org/kbuild/modules.html)

```bash
make
ls -l tsulab.ko
```

### Сборка в WSL 2

Проверено в Ubuntu 24.04 под WSL 2 с ядром `6.18.58.1-microsoft-standard-WSL2`. Для этой среды использовалось дерево исходников Microsoft той же версии в `~/wsl-kernel-6.18.58.1`, с конфигурацией из `/proc/config.gz` и готовым `Module.symvers`. [Исходники ядра WSL 6.18.58.1](https://github.com/microsoft/WSL2-Linux-Kernel/releases/tag/linux-msft-wsl-6.18.58.1)

Из папки `os_lab_3` подготовь файлы для внешних модулей и собери лабораторную:

```bash
make -C "$HOME/wsl-kernel-6.18.58.1" CC=gcc-13 LOCALVERSION= modules_prepare &&
make KDIR="$HOME/wsl-kernel-6.18.58.1" CC=gcc-13 LOCALVERSION= &&
ls -lh tsulab.ko
```

Если kbuild пишет `Skipping BTF generation` из-за отсутствия `vmlinux`, проверь, что сборка завершилась успешно и появился `tsulab.ko`. В проверенной сборке WSL модуль загрузился без этих отладочных данных.

## Проверка

Загрузи модуль и прочитай файл дважды. Во втором выводе счётчик должен вырасти минимум на три секунды.

```bash
sudo insmod ./tsulab.ko
cat /proc/tsulab
sleep 3
cat /proc/tsulab
```

Пример одной строки вывода — `Seconds since module load: 3`.

Следующая команда читает файл по одному байту. Она должна вывести полную строку и завершиться.

```bash
dd if=/proc/tsulab bs=1 status=none
```

Выгрузи модуль, проверь удаление записи и найди оба сообщения в журнале ядра.

```bash
sudo rmmod tsulab
test ! -e /proc/tsulab && echo '/proc/tsulab удалён'
sudo dmesg | grep -F -e 'Welcome to the Tomsk State University' \
                     -e 'Tomsk State University forever!' | tail -n 2
```

Чтобы проверить сброс, снова выполни `sudo insmod ./tsulab.ko` и сразу прочитай `/proc/tsulab`. Отсчёт снова будет близок к нулю. После проверки выгрузи модуль через `sudo rmmod tsulab`. Команда `make clean` удалит файлы сборки. Если при сборке указывался `KDIR`, для очистки укажи тот же каталог.

## Как устроен модуль

1. `tsulab_init()` сохраняет начальное показание `CLOCK_BOOTTIME` в наносекундах. Затем `proc_create()` регистрирует `/proc/tsulab` с правами `0444`. Приветствие попадает в журнал после успешной регистрации.
2. При чтении `tsulab_show()` вычитает начальное показание часов из текущего и делит разницу на число наносекунд в секунде. `CLOCK_BOOTTIME` учитывает время сна системы. Системные часы календарного времени на расчёт не влияют. [Документация по часам ядра](https://docs.kernel.org/core-api/timekeeping.html)
3. `single_open()` подключает `tsulab_show()` к `seq_file`. Код ядра выдаёт сформированную строку порциями, учитывает позицию чтения и сообщает конец файла. [Документация `seq_file`](https://docs.kernel.org/filesystems/seq_file.html#the-extra-simple-version)
4. `tsulab_exit()` сначала удаляет запись через `proc_remove()`, затем пишет прощальное сообщение в журнал.
