# -*- coding: utf-8 -*-
"""部署前自检：fat jar 内嵌 agent-db 的 Flyway 迁移版本是否唯一、最新版本是多少。

用法（仓库根目录）:
    python deploy/scripts/check-jar-migrations.py agent-app/agent-bootstrap/target/agent-bootstrap-0.1.0-SNAPSHOT.jar

为什么要这个脚本：2026-12-02 上线时新迁移用了 V29，与仓库已有的 V29__attachment.sql 撞号，
Flyway 直接抛 "Found more than one migration with version 29"，用户进程起不来（两次回滚）。
改名后仍然失败——`agent-platform/agent-db/target/classes` 里残留旧的 V29 文件，mvn 打包不清理，
jar 里同时存在两份 V29。这个脚本就是用来在上传前拦住这两类问题。
"""
import io
import re
import sys
import zipfile


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    jar = sys.argv[1]
    outer = zipfile.ZipFile(jar)
    names = [n for n in outer.namelist() if re.match(r"BOOT-INF/lib/agent-db-.*\.jar$", n)]
    if not names:
        print("FAIL: fat jar 里没有 agent-db 模块")
        return 1
    failed = False
    for name in names:
        inner = zipfile.ZipFile(io.BytesIO(outer.read(name)))
        versions = sorted(
            (int(m.group(1)), entry)
            for entry in inner.namelist()
            if (m := re.match(r"db/migration/V(\d+)__.*\.sql$", entry))
        )
        counts = {}
        for version, _ in versions:
            counts[version] = counts.get(version, 0) + 1
        dupes = sorted(v for v, c in counts.items() if c > 1)
        print("migrations=%d max=%s" % (len(versions), versions[-1][0] if versions else "-"))
        if dupes:
            failed = True
            for v, entry in versions:
                if v in dupes:
                    print("DUPLICATE V%d: %s" % (v, entry))
    print("RESULT: " + ("FAIL" if failed else "OK"))
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
