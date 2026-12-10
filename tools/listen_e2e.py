#!/usr/bin/env python3
"""一起听端到端实测（0.7.76）。

跑法（在 hc4 上，本地 MySQL + 本地 ammusic 已起在 127.0.0.1:18300）：
    python tools/listen_e2e.py

它做两件事：
1. 真的打 HTTP（/api.php?action=listen-*），验证服务端语义；
2. 用三个「虚拟客户端」按 0.7.76 客户端同步内核的口径跑（4 秒轮询 / 变化后 1.2 秒快轮询、
   歌不同就切、进度差 >10 秒才 seek、成员不上行），验证端到端收敛。

任何一项断言失败都会以非 0 退出，并打印明细。
"""

import json
import os
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("LISTEN_BASE", "http://127.0.0.1:18300/Accounts/api.php")
POLL_MS = 4000
FAST_POLL_MS = 1200
FAST_WINDOW = 8.0
DRIFT_MS = 10000
TAIL_MS = 5000
END_EPSILON_MS = 700

results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print(("  PASS  " if ok else "  FAIL  ") + name + (("  -> " + detail) if detail and not ok else ""))
    return ok


def http(action, token=None, body=None, query=None, method=None):
    q = {"action": action}
    q.update(query or {})
    url = BASE + "?" + urllib.parse.urlencode(q)
    data = None
    hdrs = {"Accept": "application/json"}
    if body is not None:
        data = json.dumps(body).encode()
        hdrs["Content-Type"] = "application/json"
    m = method or ("POST" if data is not None else "GET")
    last = None
    for _ in range(3):
        req = urllib.request.Request(url, data=data, headers=hdrs, method=m)
        if token:
            req.add_header("Authorization", "Bearer " + token)
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                raw = resp.read().decode("utf-8", "replace")
                try:
                    return resp.status, json.loads(raw)
                except Exception:
                    return resp.status, {"raw": raw}
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", "replace")
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, {"raw": raw}
        except Exception as exc:  # noqa: BLE001  连接被服务端 keep-alive 回收，重试即可
            last = exc
            time.sleep(0.2)
    return 0, {"error": repr(last)}


def api(action, token=None, body=None, query=None):
    """优先 POST（服务端两条路都支持），返回 (status, payload)。"""
    return http(action, token=token, body=body if body is not None else {}, query=query, method="POST")


def songs(n, dur=180):
    return [
        {
            "id": "s%d" % i,
            "name": "测试曲 %d" % i,
            "artist": "E2E",
            "album": "lab",
            "duration": dur,
            "cover": "",
            "source": "qq",
        }
        for i in range(1, n + 1)
    ]


def song_key(s):
    return (s or {}).get("id", "")


class Client:
    """按 0.7.76 ListenSyncEngine 的口径跑一个虚拟成员。"""

    def __init__(self, name, token, uid, skew=0.0):
        self.name = name
        self.token = token
        self.uid = uid
        self.skew = skew  # 设备墙上时钟偏差，只用来验证「新外推不受它影响」
        self.song = None
        self.queue = []
        self.index = -1
        self.pos = 0.0
        self.dur = 0.0
        self.playing = False
        self.pwr = False
        self.last_tick = time.time()
        self.fast_until = time.time() + FAST_WINDOW
        self.last_sync_key = None
        self.last_push_at = 0.0
        self.last_pushed_key = None
        self.last_pushed_playing = None
        self.last_seek_at = 0.0
        self.last_adopt_key = None
        self.last_adopt_at = 0.0
        self.stop = False
        self.switches = []
        self.seeks = []
        self.pauses = []
        self.pushes = 0
        self.errors = []
        self.room = None
        self.fetch_at = 0.0

    # ── 基础 ─────────────────────────────────────────────
    def wall(self):
        return time.time() + self.skew

    def is_host(self, room):
        host = room.get("hostUid") or ""
        if not host and room.get("members"):
            host = room["members"][0].get("id", "")
        return bool(host) and host == self.uid

    def current_song(self, room):
        s = room.get("song")
        if s:
            return s
        q = room.get("queue") or []
        i = room.get("queueIndex") or 0
        return q[i] if 0 <= i < len(q) else None

    def current_index(self, room):
        s = self.current_song(room)
        q = room.get("queue") or []
        if s:
            for i, item in enumerate(q):
                if item.get("id") == s.get("id"):
                    return i
        return room.get("queueIndex") or 0

    def projected(self, room):
        """0.7.76：锚点年龄 + 拿到快照后过去的时间，都不碰设备墙上时钟。"""
        if not room.get("playing") or (room.get("pushedAtMs") or 0) <= 0:
            return float(room.get("positionMs") or 0)
        age = max(0.0, (room.get("serverNowMs") or 0) - (room.get("pushedAtMs") or 0))
        since = max(0.0, (time.time() - self.fetch_at) * 1000.0)
        return (room.get("positionMs") or 0) + age + since

    def projected_old(self, room):
        """0.7.75 的算法：拿设备墙上时钟减服务端时间戳（有时钟偏差时就会错）。"""
        if not room.get("playing") or (room.get("pushedAtMs") or 0) <= 0:
            return float(room.get("positionMs") or 0)
        return (room.get("positionMs") or 0) + max(0.0, self.wall() * 1000.0 - (room.get("pushedAtMs") or 0))

    def at_queue_end(self):
        return (
            (not self.playing)
            and self.dur > 0
            and len(self.queue) > 0
            and self.index >= len(self.queue) - 1
            and self.pos >= self.dur - END_EPSILON_MS
        )

    # ── 播放器 ───────────────────────────────────────────
    def load(self, queue, index, pos_ms):
        self.queue = [dict(s) for s in queue]
        self.index = max(0, min(index, len(self.queue) - 1)) if self.queue else -1
        self.song = self.queue[self.index] if self.index >= 0 else None
        self.dur = float((self.song or {}).get("duration") or 0) * 1000.0
        self.pos = pos_ms
        self.playing = True
        self.pwr = True

    def advance_player(self, now):
        dt = max(0.0, (now - self.last_tick))
        if self.playing:
            self.pos += dt * 1000.0
            if self.dur > 0 and self.pos >= self.dur:
                if self.index + 1 <= len(self.queue) - 1:
                    self.index += 1
                    self.song = self.queue[self.index]
                    self.dur = float(self.song.get("duration") or 0) * 1000.0
                    self.pos = 0.0
                    self.switches.append((now, self.name + ":auto", song_key(self.song)))
                else:
                    self.pos = self.dur
                    self.playing = False
                    self.pwr = False

    def toggle_play(self):
        self.playing = not self.playing
        self.pwr = self.playing

    def seek(self, pos, why):
        self.pos = max(0.0, pos)
        self.last_seek_at = time.time()
        self.seeks.append((time.time(), why, round(self.pos)))

    # ── 一轮同步 ─────────────────────────────────────────
    def tick(self):
        now = time.time()
        self.advance_player(now)
        self.last_tick = now
        status, payload = api("listen-state", token=self.token, body={"code": self.room_code})
        if status != 200 or not payload.get("room"):
            self.errors.append((status, payload.get("error") or payload.get("message") or payload))
            return
        room = payload["room"]
        self.room = room
        self.fetch_at = time.time()
        key = (room.get("queueIndex"), song_key(self.current_song(room)), len(room.get("queue") or []))
        if key != self.last_sync_key:
            self.last_sync_key = key
            self.fast_until = time.time() + FAST_WINDOW
        if self.is_host(room):
            if self.song is None:
                self.adopt(room, force=True)
                return
            if room.get("playing") and self.at_queue_end():
                nxt = self.current_index(room) + 1
                if nxt <= len(room.get("queue") or []) - 1:
                    if time.time() - getattr(self, "_last_auto_adv", 0) >= 12:
                        self._last_auto_adv = time.time()
                        api("listen-skip", token=self.token, body={"code": self.room_code, "index": nxt})
                        self.fast_until = time.time() + FAST_WINDOW
                    return
            self.push(room)
            return
        if not self.adopt(room):
            self.push(room)

    def adopt(self, room, force=False):
        target = self.current_song(room)
        if not target:
            return False
        host = self.is_host(room)
        dur = float(target.get("duration") or 0) * 1000.0
        projected = self.projected(room)
        if dur > 0:
            projected = max(0.0, min(projected, dur))
        same = self.song is not None and song_key(self.song) == song_key(target)

        if not same:
            local_in_queue = self.song is not None and any(
                song_key(x) == song_key(self.song) for x in (room.get("queue") or [])
            )
            if room.get("playing") and dur > 0 and projected >= dur - TAIL_MS and local_in_queue:
                return False
            now = time.time()
            if not force and self.last_adopt_key == song_key(target) and now - self.last_adopt_at < 3.0:
                return False
            self.last_adopt_key = song_key(target)
            self.last_adopt_at = now
            self.load(room.get("queue") or [target], self.current_index(room), 0.0)
            self.seek(projected, "switch:" + song_key(target))
            if not room.get("playing"):
                if self.playing:
                    self.toggle_play()
            self.switches.append((now, self.name, song_key(target)))
            return True

        if room.get("playing") and self.at_queue_end():
            return False

        changed = False
        now = time.time()
        if not host and abs(self.pos - projected) > DRIFT_MS and now - self.last_seek_at > 3.0:
            self.seek(projected, "drift>%d" % DRIFT_MS)
            changed = True
        if not host and bool(room.get("playing")) != self.pwr:
            self.toggle_play()
            self.pauses.append((time.time(), self.name, "follow-room", room.get("playing")))
            changed = True
        return changed

    def push(self, room):
        controller = room.get("controllerUid") or room.get("hostUid") or ""
        if controller and controller != self.uid:
            return
        if self.song is None:
            return
        playing = self.pwr and not self.at_queue_end()
        now = time.time()
        changed = self.last_pushed_key != song_key(self.song) or self.last_pushed_playing != playing
        if (now - self.last_push_at) * 1000.0 < (600 if changed else 2500):
            return
        self.last_push_at = now
        self.last_pushed_key = song_key(self.song)
        self.last_pushed_playing = playing
        self.pushes += 1
        api(
            "listen-push",
            token=self.token,
            body={
                "code": self.room_code,
                "song": self.song,
                "positionMs": int(self.pos),
                "playing": playing,
            },
        )

    # ── 线程 ─────────────────────────────────────────────
    def run(self):
        while not self.stop:
            try:
                self.tick()
            except Exception as exc:  # noqa: BLE001
                self.errors.append(("exc", repr(exc)))
            wait = FAST_POLL_MS if time.time() < self.fast_until else POLL_MS
            time.sleep(wait / 1000.0)


def users(n):
    out = []
    stamp = str(int(time.time()))[-6:]
    for i in range(n):
        name = "e2e%s_%d" % (stamp, i)
        status, payload = api("register", body={"username": name, "password": "listen123456"})
        if status != 200:
            status, payload = api("login", body={"username": name, "password": "listen123456"})
        token = payload.get("token") or (payload.get("session") or {}).get("token")
        user = payload.get("user") or {}
        uid = user.get("id") or user.get("uid") or ""
        if not token:
            raise SystemExit("注册/登录失败 %s: %s %s" % (name, status, payload))
        out.append((name, token, uid))
    return out


def room_of(token, code):
    status, payload = api("listen-state", token=token, body={"code": code})
    return payload.get("room")


def wait_until(fn, timeout=12.0, step=0.2):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if fn():
                return True
        except Exception:  # noqa: BLE001
            pass
        time.sleep(step)
    return False


def main():
    print("== 一起听端到端实测 ==")
    print("服务端:", BASE)
    status, payload = api("me")
    print("连通性:", status)

    people = users(3)
    host_name, host_tok, host_uid = people[0]
    m1_name, m1_tok, m1_uid = people[1]
    m2_name, m2_tok, m2_uid = people[2]
    print("账号:", host_name, m1_name, m2_name)

    # ── 建房 ──
    queue = songs(6)
    status, payload = api("listen-create", token=host_tok, body={"name": "E2E 房间", "queue": queue, "song": queue[0]})
    room = payload.get("room") or {}
    code = room.get("code")
    if not code:
        raise SystemExit("建房失败: %s %s" % (status, payload))
    print("房间码:", code)

    check("建房返回 serverNowMs", (room.get("serverNowMs") or 0) > 0, str(room.get("serverNowMs")))
    check("建房 forceFollow 恒为 true", room.get("forceFollow") is True)
    check("建房 controllerUid=房主", room.get("controllerUid") == host_uid, str(room.get("controllerUid")))

    for name, tok, uid in people[1:]:
        st, pl = api("listen-join", token=tok, body={"code": code})
        if st != 200:
            raise SystemExit("入房失败 %s: %s %s" % (name, st, pl))

    host = Client(host_name, host_tok, host_uid)
    c1 = Client(m1_name, m1_tok, m1_uid)
    c2 = Client(m2_name, m2_tok, m2_uid)
    host.room_code = c1.room_code = c2.room_code = code
    host.load(queue, 0, 0.0)
    clients = [host, c1, c2]
    for c in clients:
        c.thread = threading.Thread(target=c.run, daemon=True)
        c.thread.start()
    time.sleep(3.0)

    check("首轮对齐：两成员都在放第一首", c1.song and song_key(c1.song) == "s1" and c2.song and song_key(c2.song) == "s1",
          "%s / %s" % (song_key(c1.song), song_key(c2.song)))

    # ── S1 房主切歌必须传导 ──
    t0 = time.time()
    st, pl = api("listen-skip", token=host_tok, body={"code": code, "index": 1})
    check("房主切歌接口 200", st == 200, str(st))
    ok1 = wait_until(lambda: c1.song and song_key(c1.song) == "s2", 6.0)
    ok2 = wait_until(lambda: c2.song and song_key(c2.song) == "s2", 6.0)
    dt1 = next((s[0] - t0 for s in c1.switches if s[2] == "s2"), 99.0)
    dt2 = next((s[0] - t0 for s in c2.switches if s[2] == "s2"), 99.0)
    check("S1 成员1 6 秒内切到 s2", ok1, "6s 内未切换")
    check("S1 成员2 6 秒内切到 s2", ok2, "6s 内未切换")
    check("S1 切歌传导延迟 ≤4s", max(dt1, dt2) <= 4.0, "c1 %.1fs / c2 %.1fs" % (dt1, dt2))

    # ── S2 房主暂停 / 继续 ──
    time.sleep(2.0)
    api("listen-push", token=host_tok, body={"code": code, "song": host.song, "positionMs": int(host.pos), "playing": False})
    host.playing = False
    host.pwr = False
    ok = wait_until(lambda: (not c1.playing) and (not c2.playing), 8.0)
    check("S2 房主暂停 → 两位成员暂停", ok, "成员仍在播放")
    api("listen-skip", token=host_tok, body={"code": code, "index": 2})
    host.load(queue, 2, 0.0)
    ok = wait_until(lambda: c1.playing and c2.playing and song_key(c1.song) == "s3" and song_key(c2.song) == "s3", 8.0)
    check("S2 房主继续（切到 s3）→ 成员跟着播 s3", ok,
          "%s/%s playing=%s/%s" % (song_key(c1.song), song_key(c2.song), c1.playing, c2.playing))

    # ── S3 10 秒容差 ──
    time.sleep(2.0)
    base = host.pos
    host.seek(base + 8000, "host-jump-8s")
    api("listen-push", token=host_tok, body={"code": code, "song": host.song, "positionMs": int(host.pos), "playing": True})
    before1 = len(c1.seeks)
    before2 = len(c2.seeks)
    time.sleep(4.0)
    check("S3 房主跳 8 秒（<10s 容差）成员不 seek", len(c1.seeks) == before1 and len(c2.seeks) == before2,
          "c1 +%d / c2 +%d" % (len(c1.seeks) - before1, len(c2.seeks) - before2))
    host.seek(base + 25000, "host-jump-25s")
    api("listen-push", token=host_tok, body={"code": code, "song": host.song, "positionMs": int(host.pos), "playing": True})
    ok = wait_until(lambda: abs(c1.pos - host.pos) < 12000 and abs(c2.pos - host.pos) < 12000, 8.0)
    check("S3 房主跳 25 秒（>10s）成员追上", ok,
          "c1 %d / c2 %d / host %d" % (c1.pos, c2.pos, host.pos))

    # ── S4 成员本地乱漂 → 自动纠偏 ──
    c1.seek(c1.pos - 15000, "member-drift-inject")
    ok = wait_until(lambda: abs(c1.pos - host.pos) < 12000, 8.0)
    check("S4 成员漂 15 秒后被纠回", ok, "%d vs %d" % (c1.pos, host.pos))

    # ── S5 时钟偏差不影响外推 ──
    skewed = Client("skew", m2_tok, m2_uid, skew=45.0)
    skewed.room_code = code
    skewed.room = room_of(m2_tok, code)
    skewed.fetch_at = time.time()
    good = skewed.projected(skewed.room)
    bad = skewed.projected_old(skewed.room)
    real = (skewed.room.get("positionMs") or 0) + max(0, (skewed.room.get("serverNowMs") or 0) - (skewed.room.get("pushedAtMs") or 0))
    check("S5 设备时钟快 45 秒时新外推仍准", abs(good - real) < 2000, "good=%d real=%d" % (good, real))
    check("S5 老外推在时钟偏差下会偏 >30 秒（说明必须改）", abs(bad - real) > 30000, "bad=%d real=%d" % (bad, real))

    # ── S6 自然播完：房主本地接下一首，成员跟着走且不被拽回 ──
    fast = [
        {"id": "f1", "name": "短曲 1", "artist": "E2E", "album": "lab", "duration": 6, "cover": "", "source": "qq"},
        {"id": "f2", "name": "短曲 2", "artist": "E2E", "album": "lab", "duration": 60, "cover": "", "source": "qq"},
    ]
    for s in fast:
        api("listen-addsong", token=host_tok, body={"code": code, "song": s})
    cur_room = room_of(host_tok, code)
    f1_index = next(i for i, x in enumerate(cur_room["queue"]) if x["id"] == "f1")
    api("listen-skip", token=host_tok, body={"code": code, "index": f1_index})
    host.load(cur_room["queue"], f1_index, 0.0)
    c2_mark = len(c2.switches)
    ok = wait_until(lambda: song_key((room_of(host_tok, code) or {}).get("song")) == "f2", 20.0)
    check("S6 房主自然播完 f1 → 房间进入 f2", ok,
          "房间仍在 %s" % song_key((room_of(host_tok, code) or {}).get("song")))
    ok = wait_until(lambda: song_key(c1.song) == "f2" and song_key(c2.song) == "f2", 12.0)
    check("S6 成员跟着进入 f2", ok, "c1 %s / c2 %s" % (song_key(c1.song), song_key(c2.song)))
    time.sleep(2.0)
    back = [s for s in c2.switches[c2_mark:] if s[2] == "f1"]
    check("S6 成员没有被拽回已唱完的 f1", not back, str(back))

    # ── S7 中途加入的新成员直接对齐当前进度 ──
    newbie_name, newbie_tok, newbie_uid = users(1)[0]
    api("listen-join", token=newbie_tok, body={"code": code})
    newbie = Client(newbie_name, newbie_tok, newbie_uid)
    newbie.room_code = code
    nb_state = room_of(newbie_tok, code)
    newbie.fetch_at = time.time()
    expect = newbie.projected(nb_state)
    newbie.thread = threading.Thread(target=newbie.run, daemon=True)
    newbie.thread.start()
    ok = wait_until(lambda: newbie.song is not None and abs(newbie.pos - expect) < 12000, 10.0)
    check("S7 新成员入房即对齐（±10s）", ok, "newbie=%s pos=%d expect=%d" % (song_key(newbie.song), newbie.pos, expect))

    # ── S8 权限：成员不能切歌，也不能顶掉房间的歌 ──
    st, pl = api("listen-skip", token=m1_tok, body={"code": code, "index": 0})
    check("S8 成员 listen-skip 被拒（403）", st == 403, "status=%s" % st)
    before_room = room_of(host_tok, code)
    api("listen-push", token=m1_tok, body={"code": code, "song": queue[5], "positionMs": 0, "playing": True})
    after_room = room_of(host_tok, code)
    check("S8 成员带歌 push 不改房间曲目",
          song_key((after_room or {}).get("song")) == song_key((before_room or {}).get("song")),
          "%s -> %s" % (song_key((before_room or {}).get("song")), song_key((after_room or {}).get("song"))))
    st, pl = api("listen-forcefollow", token=m1_tok, body={"code": code, "force": False})
    check("S8 老接口 listen-forcefollow 不再报错也不关跟听", st == 200 and (pl.get("room") or {}).get("forceFollow") is True,
          "status=%s forceFollow=%s" % (st, (pl.get("room") or {}).get("forceFollow")))

    # ── S9 加歌 / 删歌 / 排序不打断正在播 ──
    api("listen-addsong", token=m2_tok, body={"code": code, "song": songs(9)[7]})
    ok = wait_until(lambda: any(song_key(x) == "s8" for x in (room_of(host_tok, code).get("queue") or [])), 6.0)
    check("S9 成员加歌进队列", ok)
    cur_before = song_key(room_of(host_tok, code).get("song"))
    q = room_of(host_tok, code)["queue"]
    keys = [("%s|qq" % x["id"]) for x in q]
    keys[0], keys[-1] = keys[-1], keys[0]
    st, pl = api("listen-reorder", token=host_tok, body={"code": code, "songIds": keys})
    cur_after = song_key((pl.get("room") or {}).get("song"))
    check("S9 排序后当前曲目不变", st == 200 and cur_before == cur_after, "%s -> %s" % (cur_before, cur_after))

    # ── S10 连点切歌 ──
    for idx in (0, 2, 1, 4):
        api("listen-skip", token=host_tok, body={"code": code, "index": idx})
        host.load(room_of(host_tok, code)["queue"], idx, 0.0)
        time.sleep(0.35)
    final = room_of(host_tok, code)
    ok = wait_until(lambda: song_key(c1.song) == song_key(final.get("song")) and song_key(c2.song) == song_key(final.get("song")), 10.0)
    check("S10 连点 4 次切歌后成员收敛到最终曲目", ok,
          "final=%s c1=%s c2=%s" % (song_key(final.get("song")), song_key(c1.song), song_key(c2.song)))

    # ── S11 房主退出 → 房主移交，剩下的成员继续同步 ──
    api("listen-leave", token=host_tok, body={"code": code})
    host.stop = True
    ok = wait_until(lambda: (room_of(m1_tok, code) or {}).get("hostUid") in (m1_uid, m2_uid, newbie_uid), 10.0)
    newhost = ((room_of(m1_tok, code) or {}).get("hostUid") or "")
    check("S11 房主退出后房主被移交", ok, "newhost=%s" % newhost)
    if newhost == m1_uid:
        want = (room_of(m1_tok, code) or {}).get("queue") or []
        want_key = song_key(want[0]) if want else ""
        api("listen-skip", token=m1_tok, body={"code": code, "index": 0})
        ok = wait_until(lambda: song_key((room_of(m2_tok, code) or {}).get("song")) == want_key, 8.0)
        check("S11 新房主能切歌，其他人跟", ok, "期望 %s" % want_key)

    for c in [c1, c2, newbie]:
        c.stop = True
    time.sleep(0.5)

    # ── 报告 ──
    fails = [r for r in results if not r[1]]
    print("\n===== 结果 =====")
    print("用例 %d，通过 %d，失败 %d" % (len(results), len(results) - len(fails), len(fails)))
    for name, ok, detail in fails:
        print("  FAIL:", name, detail)
    print("推送次数 host=%d 成员1=%d 成员2=%d" % (host.pushes, c1.pushes, c2.pushes))
    print("成员 seek 事件: c1=%d c2=%d" % (len(c1.seeks), len(c2.seeks)))
    for c in (c1, c2):
        if c.errors:
            print("成员 %s 错误样本:" % c.name, c.errors[:3])
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
