"""На входе закрытый поток systemd-creds. В psql передаются только два UUID."""
import json
import subprocess
import sys
from uuid import UUID


def activate():
    accounts = json.load(sys.stdin)
    h, w = (UUID(accounts[role][2]) for role in ('husband', 'wife'))
    sql = f"begin; select balance_private.bootstrap('{h}','{w}'); commit;"
    subprocess.run(['docker','exec','-i','supabase-db','psql','-X','-v','ON_ERROR_STOP=1',
                    '-U','postgres','-d','postgres'],input=sql.encode(),check=True,
                   stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)


if __name__ == '__main__':
    try:
        activate()
    except Exception:
        sys.exit('Активация не подтверждена. Проверьте профили, членство, историю и миграции.')
