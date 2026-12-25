"""Проходит по экранам приложения в эмуляторе с поддельным донглом и снимает их."""
import os, re, subprocess, time

OUT = 'shots'
os.makedirs(OUT, exist_ok=True)

def adb(*a, raw=False):
    r = subprocess.run(['adb', *a], capture_output=True)
    return r.stdout if raw else r.stdout.decode('utf8', 'replace') + r.stderr.decode('utf8', 'replace')

def shot(n):
    open(f'{OUT}/{n}.png', 'wb').write(adb('exec-out', 'screencap', '-p', raw=True))
    print('снимок', n, flush=True)

def nodes():
    adb('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
    x = adb('shell', 'cat', '/sdcard/u.xml')
    return [(m[1], tuple(map(int, m[2:6]))) for m in re.finditer(r'<node[^>]*? text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x) for m in [[None, m[1], m[2], m[3], m[4], m[5]]]]

def tap(text, wait=1.5, tries=12, last=False):
    for _ in range(tries):
        hit = [b for t, b in nodes() if text.lower() in t.lower()]
        if hit:
            b = hit[-1 if last else 0]
            adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
            time.sleep(wait)
            return True
        time.sleep(1.5)
    print('НЕ НАЙДЕНО:', text, [t for t, _ in nodes() if t][:30], flush=True)
    return False

def swipe(): adb('shell', 'input', 'swipe', '500', '1700', '500', '700', '400'); time.sleep(1)

xml = '''<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name="radio">NETWORK</string><string name="host">10.0.2.2:14500</string><int name="band2" value="0" /><int name="opt_ALARM" value="1" /></map>'''
print(adb('install', '-r', 'app/build/outputs/apk/debug/app-debug.apk'))
open('p.xml', 'w').write(xml)
adb('push', 'p.xml', '/data/local/tmp/p.xml')
adb('shell', 'run-as app.radiopoisk mkdir -p shared_prefs')
print(adb('shell', 'cat /data/local/tmp/p.xml | run-as app.radiopoisk sh -c "cat > shared_prefs/radiopoisk.xml"'))
adb('logcat', '-c')
adb('shell', 'am', 'start', '-W', '-n', 'app.radiopoisk/.MainActivity'); time.sleep(3)
shot('01_start')
tap('Весь диапазон'); shot('02_bands'); tap('Свой диапазон', 1)
ed = [b for t, b in nodes()]
x = adb('shell', 'cat', '/sdcard/u.xml')
f = re.findall(r'class="android.widget.EditText"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
for box, v in zip(f[-2:], ('432', '452')):
    b = list(map(int, box)); adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); time.sleep(0.5); adb('shell', 'input', 'text', v)
tap('Сканировать', 1); tap('Старт'); tap('Подключить', 6); shot('03_scanning')
for _ in range(25):
    if any('Сканирование завершено' in t for t, _ in nodes()): break
    time.sleep(4)
shot('04_done'); tap('К списку'); shot('05_list'); swipe(); shot('06_list2')
tap('433.9', 9); shot('07_receiver')
swipe(); shot('08_receiver2')
tap('Декодер', 5, last=True); shot('09_decoder'); tap('HEX'); shot('10_hex')
tap('Анализ', 3, last=True); shot('11_params'); tap('Сигнал', 3, last=True); shot('12_signal'); tap('Статистика'); shot('13_stats')
tap('Запись', 1, last=True); tap('Начать запись', 4); shot('14_record'); tap('Остановить', 3); shot('15_files')
tap('iq_'); tap('Воспроизвести', 7); shot('16_replay')
tap('Ещё', 1, last=True); shot('17_more'); tap('Настройки'); shot('18_settings')
for i in range(3): swipe(); shot(f'19_settings{i}')
tap('Назад') or adb('shell', 'input', 'keyevent', '4'); time.sleep(1)
adb('shell', 'input', 'keyevent', '4'); time.sleep(1)
tap('Ещё', 1, last=True); tap('История'); shot('20_history'); tap('сигналов:'); shot('21_past')
adb('shell', 'input', 'keyevent', '4'); adb('shell', 'input', 'keyevent', '4'); time.sleep(1)
tap('О приложении'); shot('22_about'); adb('shell', 'input', 'keyevent', '4'); time.sleep(1)
tap('Приёмник', 1.5); shot('23_radios'); tap('tinySA Ultra, до 800', 2); shot('24_radio_set'); tap('Сканер', 1, last=True); shot('25_tinysa')
log = adb('logcat', '-d', '-v', 'brief', 'AndroidRuntime:E', '*:S')
open(f'{OUT}/crash.txt', 'w').write(log)
print('СБОИ:', log[-3000:])
