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
    """Строки текста с экрана: [(текст, [(слово, рамка), …])]. uiautomator не годится: живой водопад не даёт ему дождаться покоя."""
    open('now.png', 'wb').write(adb('exec-out', 'screencap', '-p', raw=True))
    env = {k: v for k, v in os.environ.items() if k not in ('LD_LIBRARY_PATH', 'TESSDATA_PREFIX')}
    a = subprocess.run('convert now.png -alpha off -colorspace Gray -negate -resize 150% now2.png', shell=True, capture_output=True, text=True, env=env)
    r = subprocess.run('tesseract now2.png out -l rus+eng --psm 11 tsv', shell=True, capture_output=True, text=True, env=env)
    t = open('out.tsv', encoding='utf8').read() if os.path.exists('out.tsv') else ''
    if len(t) < 200: print('распознавание:', a.returncode, a.stderr[-300:], r.returncode, r.stderr[-300:], len(t), flush=True)
    lines = {}
    for r in t.splitlines()[1:]:
        c = r.split('\t')
        if len(c) < 12 or not c[11].strip(): continue
        b = [int(int(v) / 1.5) for v in c[6:10]]
        lines.setdefault(tuple(c[1:5]), []).append((c[11], (b[0], b[1], b[0] + b[2], b[1] + b[3])))
    return [(' '.join(w for w, _ in l), l) for l in lines.values()]

def tap(text, wait=1.5, tries=5, last=False):
    for _ in range(tries):
        hit = []
        for full, words in nodes():
            k = full.lower().find(text.lower())
            if k < 0: continue
            n, box = 0, []
            for w, b in words:
                if n < k + len(text) and n + len(w) > k: box.append(b)
                n += len(w) + 1
            hit.append((sum(b[0] + b[2] for b in box) // (2 * len(box)), sum(b[1] + b[3] for b in box) // (2 * len(box))))
        if hit:
            hit.sort(key=lambda p: p[1])
            x, y = hit[-1 if last else 0]
            adb('shell', 'input', 'tap', str(x), str(y))
            time.sleep(wait)
            return True
        time.sleep(1)
    print('НЕ НАЙДЕНО:', text, [t for t, _ in nodes()][:40], flush=True)
    return False

def press(text, wait=1.5):
    """Кнопка на неподвижном экране: здесь разметка читается обычным способом."""
    adb('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
    x = adb('shell', 'cat', '/sdcard/u.xml')
    m = [t for t in re.finditer(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x) if t[1].lower() == text.lower()]
    if not m: print('НЕ НАЙДЕНО (разметка):', text, flush=True); return
    a, b, c, d = map(int, m[-1].groups()[1:])
    adb('shell', 'input', 'tap', str((a + c) // 2), str((b + d) // 2)); time.sleep(wait)

def at(x, y, wait=2): adb('shell', 'input', 'tap', str(x), str(y)); time.sleep(wait)

def tab(i, wait=2): adb('shell', 'input', 'tap', str(int(1080 * (i + 0.5) / 6)), '1716'); time.sleep(wait)
def back(): adb('shell', 'input', 'keyevent', '4'); time.sleep(1.2)

def swipe(): adb('shell', 'input', 'swipe', '540', '1450', '540', '600', '500'); time.sleep(1)

xml = '''<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name="radio">NETWORK</string><string name="host">10.0.2.2:14500</string><int name="band2" value="0" /><int name="opt_ALARM" value="1" /></map>'''
print(adb('install', '-r', 'app/build/outputs/apk/debug/app-debug.apk'))
open('p.xml', 'w').write(xml)
adb('push', 'p.xml', '/data/local/tmp/p.xml')
adb('shell', 'run-as app.radiopoisk mkdir -p shared_prefs')
print(adb('shell', 'cat /data/local/tmp/p.xml | run-as app.radiopoisk sh -c "cat > shared_prefs/radiopoisk.xml"'))
adb('logcat', '-c')
adb('shell', 'am', 'start', '-W', '-n', 'app.radiopoisk/.MainActivity'); time.sleep(3)
shot('01_start')
tap('Весь диапазон'); shot('02_bands'); swipe(); tap('Свой диапазон', 2); shot('02_custom')
adb('shell', 'input', 'text', '432'); adb('shell', 'input', 'keyevent', '61'); time.sleep(0.7)  # Tab во второе поле
adb('shell', 'input', 'text', '452'); time.sleep(0.7); shot('02_filled')
press('Сканировать', 2); shot('03_a'); press('Старт', 2); shot('03_b'); press('Подключить', 6); shot('03_scanning')
for _ in range(20):
    if any('завершено' in t for t, _ in nodes()): break
    time.sleep(4)
shot('04_done'); back(); time.sleep(1); shot('05_list'); swipe(); shot('06_list2')
swipe(); tap('EV1527', 9); shot('07_receiver'); swipe(); shot('08_receiver2')
tab(3, 5); shot('09_decoder'); at(540, 822); shot('10_hex')
tab(2, 3); shot('11_params'); at(540, 275, 4); shot('12_signal'); tap('Статистика'); shot('13_stats')
tab(4); at(540, 702, 4); shot('14_record'); at(540, 702, 3); shot('15_files')
at(540, 960); shot('15_menu'); tap('Воспроизвести', 7) or back(); shot('16_replay')
tab(5); shot('17_more'); tap('Настройки'); shot('18_settings')
for i in range(3): swipe(); shot(f'19_settings{i}')
back(); tap('История'); shot('20_history'); tap('сигналов'); shot('21_past'); back(); back()
tap('приложении'); shot('22_about'); back()
adb('shell', 'input', 'tap', '400', '440'); time.sleep(2); shot('23_radios'); swipe(); swipe(); shot('23_radios2'); tap('Ultra', 3); shot('24_radio_set'); tab(0); shot('25_tinysa')
log = adb('logcat', '-d', '-v', 'brief', 'AndroidRuntime:E', '*:S')
open(f'{OUT}/crash.txt', 'w').write(log)
print('СБОИ:', log[-3000:])
