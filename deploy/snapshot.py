"""Копирование даже при активной записи. Каталог назначения должен быть закрытым."""
import os
import sqlite3
import sys
from contextlib import closing
from pathlib import Path


def snapshot(source, target):
    target.touch(mode=0o600, exist_ok=False)
    with closing(sqlite3.connect(source.resolve().as_uri() + '?mode=ro', uri=True)) as src, \
            closing(sqlite3.connect(target)) as dst:
        src.backup(dst)
        if dst.execute('pragma integrity_check').fetchall() != [('ok',)]:
            raise RuntimeError('Повреждена база привязок')
        dst.execute('select role,phone from paired').fetchall()


if __name__ == '__main__':
    os.umask(0o077)
    snapshot(*map(Path,sys.argv[1:]))
