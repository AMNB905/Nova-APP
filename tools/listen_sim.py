#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""一起听全场景仿真（对齐 Nova 0.7.77 的真实前后端逻辑）。

三方建模：
  Server  —— 照 internal/accounts/listen.go 的 listenPush / listenSkip /
             listenAddSong / listenRemoveSong / listenReorder /
             listenHeartbeat / roomView 口径。
  Client  —— 照 data/listen/ListenSyncEngine.kt 的 POLL/FAST_POLL/adopt/push
             节流与 seek 容差。
  Player  —— 照 Media3 + PlaybackManager.playContext（换曲要 prepare，
             播完自动接下一首）。

网络时延：所有上行请求都进时延队列（60~350ms 抖动），
这样「切歌瞬间还在路上的那次 push」能被真实复现。

用法：
  python tools/listen_sim.py                 # 修复后逻辑，期望全 PASS
  python tools/listen_sim.py --legacy        # 复现 0.7.77：切歌被拽回上一首
  python tools/listen_sim.py --trace switch  # 打印某个场景的时间线
"""

from __future__ import annotations

import argparse
import random
import sys
from dataclasses import dataclass

# ---------------------------------------------------------------- 常量（与 Kotlin 对齐）
POLL_MS = 4_000
FAST_POLL_MS = 1_200
FAST_WINDOW_MS = 8_000
DRIFT_MS = 10_000
TAIL_MS = 5_000
SEEK_GAP_MS = 3_000
PUSH_GAP_MS = 2_500
PUSH_MIN_GAP_MS = 600
HEARTBEAT_MS = 8_000
AUTO_ADVANCE_GAP_MS = 12_000

STEP_MS = 100
PREPARE_MS = (300, 1_400)          # playContext → 真正出声
LATENCY_MS = (60, 350)             # 上行请求时延
STALE_GUARD_MS = 3_000             # 服务端：切走后 N 秒内不接受「切回刚才那首」
ONLINE_MS = 30_000                 # 30 秒内有动静算在线

MODES = ("legacy", "fixed")


@dataclass(frozen=True)
class Song:
    key: str
    title: str
    dur: int = 30_000

    def as_dict(self) -> dict:
        return {"key": self.key, "id": self.key, "title": self.title,
                "artist": "测试", "durationMs": self.dur, "source": "local"}


S1, S2, S3, S4 = (Song("s1", "第一首"), Song("s2", "第二首"),
                  Song("s3", "第三首"), Song("s4", "第四首"))


# ---------------------------------------------------------------- 服务端
class Room:
    def __init__(self, code: str, host_uid: str, host_name: str):
        self.code = code
        self.name = "一起听"
        self.host_uid = host_uid
        self.controller_uid = host_uid
        self.members: list[str] = [host_uid]
        self.names = {host_uid: host_name}
        self.queue: list[Song] = []
        self.index = 0
        self.position_ms = 0
        self.playing = False
        self.pushed_at = 0
        self.revision = 0
        self.chat: list[dict] = []
        self.chat_seq = 0
        # 统计
        self.total_duration = 0
        self.total_count = 0
        self.play_log: dict[str, int] = {}
        self.member_seconds: dict[str, int] = {}
        self.member_count: dict[str, int] = {}
        self.member_seen: dict[str, int] = {}
        # 防抖
        self.prev_key: str | None = None
        self.last_switch_at = -999_999
        self.invites: dict[str, int] = {}

    def current(self) -> Song | None:
        if not self.queue:
            return None
        return self.queue[min(self.index, len(self.queue) - 1)]

    def count_play(self, song: Song | None, uid: str):
        if song is None:
            return
        self.play_log[song.key] = self.play_log.get(song.key, 0) + 1
        self.total_count += 1
        if uid in self.members:
            self.member_count[uid] = self.member_count.get(uid, 0) + 1

    def add_seconds(self, uid: str, sec: int, now: int):
        sec = max(0, min(15, sec))
        self.member_seen[uid] = now
        if sec <= 0 or uid not in self.members:
            return
        self.member_seconds[uid] = self.member_seconds.get(uid, 0) + sec
        self.total_duration += sec


class Server:
    def __init__(self, guard_stale: bool = True, allow_append_push: bool = False):
        self.rooms: dict[str, Room] = {}
        self.guard_stale = guard_stale
        self.allow_append_push = allow_append_push   # 旧口径：push 陌生歌＝追加并切过去
        self.now = 0
        self.log: list[str] = []

    # -- 基础 --
    def _room(self, code: str | None) -> Room | None:
        return self.rooms.get((code or "").upper())

    def create(self, uid: str, name: str, now: int) -> Room:
        self.leave_all(uid)
        room = Room(f"R{len(self.rooms) + 1}", uid, name)
        self.rooms[room.code] = room
        room.member_seen[uid] = now
        self.log.append(f"create {room.code} by {name}")
        return room

    def leave_all(self, uid: str):
        for code in list(self.rooms):
            if uid in self.rooms[code].members:
                self.leave(code, uid, self.now)

    def join(self, code: str, uid: str, name: str, now: int) -> Room | None:
        room = self._room(code)
        if room is None:
            return None
        if uid not in room.members:
            self.leave_all(uid)
            room = self._room(code)
            if room is None:
                return None
            room.members.append(uid)
            room.names[uid] = name
        room.member_seen[uid] = now
        return room

    def leave(self, code: str, uid: str, now: int):
        room = self._room(code)
        if room is None:
            return
        if uid in room.members:
            room.members.remove(uid)
            room.member_seen.pop(uid, None)
        if not room.members:
            self.rooms.pop(code, None)
            self.log.append(f"room {code} closed")
            return
        if room.host_uid == uid:
            room.host_uid = room.members[0]
            room.controller_uid = room.host_uid
            self.log.append(f"host transfer -> {room.host_uid}")

    def transfer(self, code: str, uid: str, target: str) -> bool:
        room = self._room(code)
        if room is None or room.host_uid != uid or target not in room.members:
            return False
        room.host_uid = target
        room.controller_uid = target
        self.log.append(f"transfer {uid} -> {target}")
        return True

    def invite(self, code: str, uid: str, target: str, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        room.invites[target] = now + 3_600_000
        return True

    # -- 播放态 --
    def _switch(self, room: Room, idx: int, position: int, playing: bool, uid: str, now: int):
        cur = room.current()
        room.prev_key = cur.key if cur else None
        room.index = idx
        room.position_ms = max(0, position)
        room.playing = playing
        room.pushed_at = now
        room.revision += 1
        room.controller_uid = uid
        room.last_switch_at = now
        room.count_play(room.current(), uid)

    def push(self, code: str, uid: str, song: Song | None, position: int,
             playing: bool, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        cur = room.current()
        controller = room.controller_uid or room.host_uid

        if song is not None and cur is not None and song.key != cur.key:
            if uid not in (controller, room.host_uid):
                return False                      # 成员不能替全房换歌
            idx = next((i for i, s in enumerate(room.queue) if s.key == song.key), -1)
            if idx < 0:
                if not self.allow_append_push:
                    return False                  # 队列里没这首：请走 add-song
                room.queue.append(song)
                idx = len(room.queue) - 1
            if (self.guard_stale and room.prev_key == song.key
                    and now - room.last_switch_at < STALE_GUARD_MS):
                self.log.append(f"drop stale push {song.key} by {uid}")
                return False                      # 迟到的「拽回上一首」
            if idx == room.index:
                room.position_ms = max(0, position)
                room.playing = playing
                room.pushed_at = now
                room.revision += 1
                return True
            self._switch(room, idx, position, playing, uid, now)
            self.log.append(f"push switch -> {song.key} by {uid}")
            return True

        if not room.queue and song is not None:   # 空房第一首
            room.queue = [song]
            room.index = 0
            room.position_ms = max(0, position)
            room.playing = playing
            room.pushed_at = now
            room.revision += 1
            room.count_play(song, uid)
            return True

        if uid != controller:
            return False                          # 同一首歌只认控制者进度
        room.position_ms = max(0, position)
        room.playing = playing
        room.pushed_at = now
        room.revision += 1
        return True

    def skip(self, code: str, uid: str, idx: int, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        if not 0 <= idx < len(room.queue):
            return False
        if room.host_uid and uid != room.host_uid:
            return False                          # 只有房主能切歌
        if idx == room.index and room.playing:
            return True
        self._switch(room, idx, 0, True, room.host_uid, now)
        self.log.append(f"skip -> {room.queue[idx].key} by {uid}")
        return True

    def add_song(self, code: str, uid: str, song: Song, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        if any(s.key == song.key for s in room.queue):
            return False
        room.queue.append(song)
        if len(room.queue) == 1:
            room.index = 0
            room.position_ms = 0
            room.playing = True
            room.pushed_at = now
            room.controller_uid = room.host_uid
            room.revision += 1
            room.count_play(song, uid)
        room.revision += 1
        return True

    def remove_song(self, code: str, uid: str, index: int, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members or not 0 <= index < len(room.queue):
            return False
        removed = room.queue[index]
        removed_current = index == room.index
        room.queue.pop(index)
        if not room.queue:
            room.index = 0
            room.position_ms = 0
            room.playing = False
            room.pushed_at = now
            room.revision += 1
        elif index < room.index:
            room.index -= 1
        elif removed_current:
            room.index = min(room.index, len(room.queue) - 1)
            room.position_ms = 0
            room.playing = True
            room.pushed_at = now
            room.controller_uid = room.host_uid
            room.count_play(room.current(), uid)
            room.prev_key = removed.key
            room.last_switch_at = now
            room.revision += 1
        self.log.append(f"remove {removed.key} current={removed_current}")
        return True

    def reorder(self, code: str, uid: str, keys: list[str]) -> bool:
        room = self._room(code)
        if room is None or len(keys) != len(room.queue):
            return False
        by_key = {s.key: s for s in room.queue}
        if any(k not in by_key for k in keys):
            return False
        cur = room.current()
        room.queue = [by_key[k] for k in keys]
        if cur is not None:
            room.index = next(i for i, s in enumerate(room.queue) if s.key == cur.key)
        room.revision += 1
        return True

    def chat(self, code: str, uid: str, text: str, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        room.chat.append({"uid": uid, "name": room.names.get(uid, ""), "text": text, "ts": now})
        room.chat_seq += 1
        return True

    def heartbeat(self, code: str, uid: str, incr: int, now: int) -> bool:
        room = self._room(code)
        if room is None or uid not in room.members:
            return False
        room.add_seconds(uid, incr, now)
        return True

    # -- 视图 --
    def view(self, code: str | None, viewer: str, now: int) -> dict | None:
        room = self._room(code)
        if room is None or viewer not in room.members:
            return None
        cur = room.current()
        members = [{
            "uid": uid,
            "name": room.names.get(uid, ""),
            "online": now - room.member_seen.get(uid, 0) < ONLINE_MS,
            "lastSeen": room.member_seen.get(uid, 0),
            "listenSeconds": room.member_seconds.get(uid, 0),
            "listenCount": room.member_count.get(uid, 0),
            "isHost": uid == room.host_uid,
        } for uid in room.members]
        titles = {s.key: s.title for s in room.queue}
        rank = [{"key": k, "title": titles.get(k, k), "playCount": v}
                for k, v in sorted(room.play_log.items(), key=lambda kv: -kv[1])]
        return {
            "code": room.code,
            "name": room.name,
            "hostUid": room.host_uid,
            "controllerUid": room.controller_uid,
            "members": members,
            "song": cur.as_dict() if cur else None,
            "queue": [s.as_dict() for s in room.queue],
            "queueIndex": room.index,
            "positionMs": room.position_ms,
            "playing": room.playing,
            "pushedAtMs": room.pushed_at,
            "revision": room.revision,
            "serverNowMs": now,
            "chat": list(room.chat),
            "chatSeq": room.chat_seq,
            "stats": {
                "totalDuration": room.total_duration,
                "totalCount": room.total_count,
                "rank": rank,
            },
        }


# ---------------------------------------------------------------- 播放器
class Player:
    """Media3 近似：playContext 要 prepare 才出声，播完自动接下一首。"""

    def __init__(self, rng: random.Random):
        self.rng = rng
        self.queue: list[Song] = []
        self.index = 0
        self.pos = 0
        self.intent = False           # playWhenReady
        self.ready = True
        self.pending: tuple | None = None

    @property
    def song(self) -> Song | None:
        return self.queue[min(self.index, len(self.queue) - 1)] if self.queue else None

    @property
    def key(self) -> str | None:
        s = self.song
        return s.key if s else None

    @property
    def dur(self) -> int:
        s = self.song
        return s.dur if s else 0

    @property
    def is_playing(self) -> bool:
        return bool(self.ready and self.intent and self.queue)

    @property
    def at_end(self) -> bool:
        return bool(self.queue) and self.index >= len(self.queue) - 1 and self.pos >= self.dur

    def play_context(self, queue: list[Song], index: int, pos: int, now: int):
        if not queue:
            return
        idx = max(0, min(index, len(queue) - 1))
        self.queue = list(queue)
        self.index = idx
        self.pos = max(0, pos)
        self.intent = True
        self.ready = False
        self.pending = (now + self.rng.randint(*PREPARE_MS), list(queue), idx, max(0, pos))

    def seek(self, pos: int):
        if self.queue:
            self.pos = max(0, min(pos, self.dur))

    def tick(self, dt: int, now: int):
        if self.pending and now >= self.pending[0]:
            _, _, _, pos = self.pending
            self.pos = pos
            self.ready = True
            self.pending = None
        if not self.is_playing:
            return
        self.pos += dt
        while self.queue and self.pos >= self.dur:
            if self.index < len(self.queue) - 1:
                self.pos -= self.dur
                self.index += 1
            else:
                self.pos = self.dur
                self.intent = False
                break


# ---------------------------------------------------------------- 客户端引擎
class Client:
    def __init__(self, case: "Case", name: str, uid: str, host: bool = False):
        self.case = case
        self.name = name
        self.uid = uid
        self.is_host_flag = host
        self.player = Player(case.rng)
        self.code: str | None = None
        self.online = True
        self.next_tick = case.rng.randint(0, POLL_MS)
        self.fast_until = 0
        self.last_sync_key: str | None = None
        self.last_push_at = 0
        self.last_pushed: tuple | None = None
        self.last_seek_at = 0
        self.last_advance_at = 0
        self.last_hb_tick = 0
        self.last_hb_sent = 0
        self.pending_ms = 0
        self.history: list[tuple[int, str]] = []
        self.last_local_key: str | None = None
        self.last_local_change_at = 0
        self.last_room_change_at = 0

    def _post(self, fn):
        self.case.post(self.case.rng.randint(*LATENCY_MS), fn)

    def join(self, code: str):
        self.code = code
        self._post(lambda: self.case.srv.join(code, self.uid, self.name, self.case.now))

    # -- 轮询 --
    def tick(self, now: int):
        if not self.code or not self.online:
            return
        room = self.case.srv.view(self.code, self.uid, now)
        if room is None:
            return
        self._heartbeat(now)
        song = room["song"]
        if song is None:
            self.history.append((now, self.player.key or ""))
            return
        key = song["key"]
        sync_key = f"{room['code']}#{room['queueIndex']}#{key}"
        changed = sync_key != self.last_sync_key
        if changed:
            self.last_sync_key = sync_key
            self.last_room_change_at = now
            self.fast_until = now + FAST_WINDOW_MS
        if self.player.key != self.last_local_key:
            self.last_local_key = self.player.key
            self.last_local_change_at = now
        self.history.append((now, self.player.key or ""))

        if self.is_host_flag:
            self._host_tick(room, key, now, changed)
        else:
            self._member_tick(room, key, now)

    # -- 房主 --
    def _host_tick(self, room, key: str, now: int, changed: bool):
        if self.player.key is None:
            self._adopt(room, key, now)
            return
        if self.player.key != key and self.case.mode == "fixed":
            if self.last_room_change_at > self.last_local_change_at:
                # 房间比本地新：是「别处」把歌换走了（界面点下一首、通知栏、另一台设备）。
                # 0.7.77 这里什么都不做，于是下一轮 push 又把全房推回上一首。
                self._adopt(room, key, now, force=True)
            else:
                # 本地比房间新：自己播完接下一首，把这次换歌推给全房
                self._push(room, key, now)
            return
        if room["playing"] and self.player.at_end:
            self._auto_next(room, now)
            return
        self._push(room, key, now)

    def _member_tick(self, room, key: str, now: int):
        self._adopt(room, key, now)

    # -- 跟随 --
    def _projected(self, room) -> int:
        if not room["playing"] or room["pushedAtMs"] <= 0:
            p = room["positionMs"]
        else:
            p = room["positionMs"] + max(0, room["serverNowMs"] - room["pushedAtMs"])
        dur = room["song"]["durationMs"] if room["song"] else 0
        return max(0, min(p, dur)) if dur else max(0, p)

    def _adopt(self, room, key: str, now: int, force: bool = False) -> bool:
        local = self.player.key
        projected = self._projected(room)
        if local != key:
            dur = room["song"]["durationMs"]
            if (room["playing"] and projected >= dur - TAIL_MS and local is not None
                    and any(s["key"] == local for s in room["queue"])):
                return False                       # 房间这首快唱完：不往回拽
            self.player.play_context([self._to_song(s) for s in room["queue"]],
                                     room["queueIndex"], projected, now)
            if not room["playing"]:
                self.player.intent = False
            return True
        if not self.is_host_flag:
            if abs(self.player.pos - projected) > DRIFT_MS and now - self.last_seek_at > SEEK_GAP_MS:
                self.last_seek_at = now
                self.player.seek(projected)
            if room["playing"] != self.player.intent and not self.player.at_end:
                self.player.intent = room["playing"]
        return False

    @staticmethod
    def _to_song(d: dict) -> Song:
        return Song(d["key"], d.get("title", d["key"]), int(d.get("durationMs") or 30_000))

    # -- 上行 --
    def _host_allowed(self, room) -> bool:
        return self.uid in (room["controllerUid"] or room["hostUid"], room["hostUid"])

    def _push(self, room, key: str, now: int):
        local = self.player.key
        if local is None or not self._host_allowed(room):
            return
        if self.case.mode == "legacy":
            self._push_legacy(room, key, local, now)
            return
        song = None
        if local != key:
            # 本地比房间新（自己播完接下一首）才允许上报换歌；
            # 房间比本地新时已经在上面 adopt 了，走不到这里。
            if self.last_local_change_at <= self.last_room_change_at:
                return
            hit = next((s for s in room["queue"] if s["key"] == local), None)
            if hit is None:
                return                             # 队列里没这首：不往房间塞
            song = self._to_song(hit)
        playing = self.player.intent and not self.player.at_end
        payload = (local, playing)
        gap = PUSH_MIN_GAP_MS if payload != self.last_pushed else PUSH_GAP_MS
        if now - self.last_push_at < gap:
            return
        self.last_push_at = now
        self.last_pushed = payload
        pos, code = int(self.player.pos), self.code
        self._post(lambda: self.case.srv.push(code, self.uid, song, pos, playing, self.case.now))

    def _push_legacy(self, room, key: str, local: str, now: int):
        """0.7.77：本地是谁就推谁，切歌窗口里推上去的就是上一首。"""
        playing = self.player.intent and not self.player.at_end
        payload = (local, playing)
        gap = PUSH_MIN_GAP_MS if payload != self.last_pushed else PUSH_GAP_MS
        if now - self.last_push_at < gap:
            return
        self.last_push_at = now
        self.last_pushed = payload
        song = None
        if local != key:
            hit = next((s for s in room["queue"] if s["key"] == local), None)
            song = self._to_song(hit) if hit else Song(local, local)
        pos, code = int(self.player.pos), self.code
        self._post(lambda: self.case.srv.push(code, self.uid, song, pos, playing, self.case.now))

    def _auto_next(self, room, now: int):
        nxt = room["queueIndex"] + 1
        if nxt > len(room["queue"]) - 1 or now - self.last_advance_at < AUTO_ADVANCE_GAP_MS:
            return
        self.last_advance_at = now
        code = self.code
        self._post(lambda: self.case.srv.skip(code, self.uid, nxt, self.case.now))

    # -- 心跳 --
    def _heartbeat(self, now: int):
        listening = self.player.is_playing
        if self.last_hb_tick and listening:
            self.pending_ms += min(15_000, now - self.last_hb_tick)
        self.last_hb_tick = now
        if now - self.last_hb_sent < HEARTBEAT_MS:
            return
        self.last_hb_sent = now
        incr = self.pending_ms // 1000
        self.pending_ms = 0
        if incr > 0:
            code = self.code
            self._post(lambda: self.case.srv.heartbeat(code, self.uid, int(incr), self.case.now))


# ---------------------------------------------------------------- 场景框架
class Case:
    def __init__(self, name: str, mode: str = "fixed", seed: int = 7):
        self.name = name
        self.mode = mode
        self.rng = random.Random(seed)
        self.srv = Server(guard_stale=(mode == "fixed"), allow_append_push=(mode == "legacy"))
        self.now = 0
        self.queue: list[tuple[int, int, object]] = []
        self.fails: list[str] = []
        self.trace = (name == globals().get("TRACE_SCENARIO", ""))
        self._seq = 0
        self._uid = 1
        self.host = self._new_client("房主", host=True)
        self.m1 = self._new_client("成员1")
        self.m2 = self._new_client("成员2")
        self.m3: Client | None = None

    def _new_client(self, name: str, host: bool = False) -> Client:
        if host:
            uid = "u-host"
        else:
            self._uid += 1
            uid = f"u-{self._uid}"
        return Client(self, name, uid, host)

    def post(self, delay: int, fn):
        self._seq += 1
        self.queue.append((self.now + delay, self._seq, fn))

    # -- 断言 --
    def fail(self, msg: str):
        self.fails.append(f"{self.now // 1000}s {msg}")

    def expect(self, ok: bool, msg: str):
        if not ok:
            self.fail(msg)

    # -- 驱动 --
    def advance(self, ms: int):
        for _ in range(0, max(STEP_MS, ms), STEP_MS):
            self.step()

    def step(self):
        self.now += STEP_MS
        due = [q for q in self.queue if q[0] <= self.now]
        if due:
            self.queue = [q for q in self.queue if q[0] > self.now]
            for _, _, fn in sorted(due, key=lambda x: x[0]):
                fn()
        for c in (self.host, self.m1, self.m2, self.m3):
            if c is None:
                continue
            c.player.tick(STEP_MS, self.now)
            if self.now >= c.next_tick:
                c.tick(self.now)
                poll = FAST_POLL_MS if self.now < c.fast_until else POLL_MS
                c.next_tick = self.now + poll
        if self.trace and self.now % 1_000 == 0:
            self._trace()

    def _trace(self):
        room = self.room()
        cur = room.current().key if room and room.current() else "-"
        parts = []
        for c in self.all_clients():
            parts.append(f"{c.name}={c.player.key or '-'}@{c.player.pos // 1000}s")
        print(f"  {self.now // 1000:3}s 房间={cur} idx={room.index if room else '-'} "
              f"playing={room.playing if room else '-'} | " + " ".join(parts))

    def room(self) -> Room | None:
        return self.srv.rooms.get(self.host.code or "")

    def cur_key(self) -> str | None:
        room = self.room()
        cur = room.current() if room else None
        return cur.key if cur else None

    def room_position(self) -> int:
        room = self.room()
        if room is None:
            return 0
        return room.position_ms + (self.now - room.pushed_at if room.playing else 0)

    # -- 动作 --
    def boot(self, songs: list[Song]):
        room = self.srv.create(self.host.uid, self.host.name, self.now)
        self.host.code = room.code
        self.host._post(lambda: self.srv.join(room.code, self.host.uid, self.host.name, self.now))
        for s in songs:
            self.srv.add_song(room.code, self.host.uid, s, self.now)
        self.host.player.play_context(list(songs), 0, 0, self.now)
        for c in (self.m1, self.m2):
            c.join(room.code)
        self.advance(3_000)

    def user_skip(self, idx: int):
        """房主在界面上切歌。legacy=界面只改房间不动播放器（0.7.77 现状）。"""
        room = self.room()
        if room is None:
            return
        if self.mode == "fixed":
            self.host.player.play_context(list(room.queue), idx, 0, self.now)
        code = room.code
        self.post(self.rng.randint(*LATENCY_MS), lambda: self.srv.skip(code, self.host.uid, idx, self.now))
        for c in self.all_clients():
            c.fast_until = self.now + FAST_WINDOW_MS
            c.next_tick = min(c.next_tick, self.now + 150)

    def user_pause(self, playing: bool):
        """房主按播放/暂停：本地播放器与房间一起变。"""
        self.host.player.intent = playing
        code = self.host.code
        pos = int(self.host.player.pos)
        self.post(self.rng.randint(*LATENCY_MS),
                  lambda: self.srv.push(code, self.host.uid, None, pos, playing, self.now))

    def all_clients(self) -> list[Client]:
        return [c for c in (self.host, self.m1, self.m2, self.m3) if c is not None]

    def wait_align(self, key: str, ms: int = 8_000) -> bool:
        start = self.now
        while self.now - start < ms:
            self.advance(STEP_MS)
            if all(c.player.key == key for c in self.all_clients()):
                return True
        return False

    def bounce_count(self, key: str) -> int:
        """「到了 key 又被拽走」的段数（A→key→B）。"""
        n = 0
        for c in self.all_clients():
            seq = [k for _, k in c.history if k]
            for i in range(1, len(seq) - 1):
                if seq[i] == key and seq[i - 1] != key and seq[i + 1] != key:
                    n += 1
        return n


# ---------------------------------------------------------------- 场景
def case_switch(mode: str, seed: int) -> Case:
    c = Case("switch", mode, seed)
    c.boot([S1, S2, S3])
    c.expect(c.cur_key() == S1.key, "开播应在第一首")
    c.user_skip(1)
    ok = c.wait_align(S2.key, 6_000)
    c.expect(ok, f"点下一首后 6 秒内全房应到 s2，实际 房主={c.host.player.key} "
                 f"成员1={c.m1.player.key} 成员2={c.m2.player.key}")
    c.expect(c.cur_key() == S2.key, f"房间应稳定在第二首，实际 {c.cur_key()}")
    c.advance(4_000)
    c.expect(c.cur_key() == S2.key, f"4 秒后房间不该被拽走，实际 {c.cur_key()}")
    c.expect(c.bounce_count(S2.key) == 0, "不应出现「到第二首又被拽回上一首」")
    return c


def case_natural(mode: str, seed: int) -> Case:
    c = Case("natural", mode, seed)
    shorts = [Song("n1", "短一", 12_000), Song("n2", "短二", 12_000), Song("n3", "短三", 12_000)]
    c.boot(shorts)
    c.advance(20_000)                          # 12s 播完 + 4s 轮询 + 时延
    c.expect(c.cur_key() == "n2", f"自然播完应接第二首，实际 {c.cur_key()}")
    ok = c.wait_align("n2", 6_000)
    c.expect(ok, f"全员应跟到第二首，实际 房主={c.host.player.key} 成员1={c.m1.player.key}")
    c.expect(c.cur_key() == "n2", f"自然接歌后房间应停在第二首，实际 {c.cur_key()}")
    c.expect(c.bounce_count("n2") <= 1, "自然接歌不该出现反复回跳")
    return c


def case_jump(mode: str, seed: int) -> Case:
    c = Case("jump", mode, seed)
    c.boot([S1, S2, S3, S4])
    c.advance(2_000)
    c.user_skip(2)
    ok = c.wait_align(S3.key, 6_000)
    c.expect(ok, f"跳第三首后应全房到 s3，实际 房主={c.host.player.key} 成员1={c.m1.player.key}")
    c.advance(3_000)
    c.expect(c.cur_key() == S3.key, f"跳歌后房间应稳定在第三首，实际 {c.cur_key()}")
    return c


def case_member_add(mode: str, seed: int) -> Case:
    c = Case("member-add", mode, seed)
    c.boot([S1, S2])
    c.advance(2_000)
    before = c.cur_key()
    room = c.room()
    c.post(120, lambda: c.srv.add_song(room.code, c.m1.uid, S3, c.now))
    c.advance(4_000)
    c.expect(c.cur_key() == before, f"成员加歌不该打断当前曲目，实际 {c.cur_key()}")
    c.expect(len(c.room().queue) == 3, "队列应变成 3 首")
    c.expect(all(x.player.key == before for x in c.all_clients()), "加歌后大家仍在原曲目")
    return c


def case_member_play(mode: str, seed: int) -> Case:
    c = Case("member-play", mode, seed)
    c.boot([S1, S2])
    c.advance(3_000)
    c.m1.player.intent = False                 # 成员自己按了暂停
    c.advance(8_000)
    c.expect(c.m1.player.intent, "成员被暂停后应被拉回播放（房间在播）")
    c.expect(abs(c.m1.player.pos - c.room_position()) < 12_000, "成员进度应贴近房间")
    return c


def case_host_pause(mode: str, seed: int) -> Case:
    c = Case("host-pause", mode, seed)
    c.boot([S1, S2])
    c.advance(3_000)
    c.advance(1_000)
    c.user_pause(False)
    c.advance(7_000)
    c.expect(all(not x.player.intent for x in c.all_clients()), "房主暂停应传导全房")
    c.user_pause(True)
    c.advance(7_000)
    c.expect(all(x.player.intent for x in c.all_clients()), "房主继续播放应传导全房")
    c.expect(c.cur_key() == S1.key, "暂停/继续不该换歌")
    return c


def case_remove(mode: str, seed: int) -> Case:
    c = Case("remove", mode, seed)
    c.boot([S1, S2, S3])
    c.advance(3_000)
    room = c.room()
    c.post(120, lambda: c.srv.remove_song(room.code, c.host.uid, 0, c.now))
    ok = c.wait_align(S2.key, 9_000)
    c.expect(ok, f"删掉正在播的这首后应顺位到第二首，实际 房主={c.host.player.key} "
                 f"成员1={c.m1.player.key} 成员2={c.m2.player.key}")
    c.expect(c.cur_key() == S2.key, f"删除后房间应停在第二首，实际 {c.cur_key()}")
    return c


def case_reorder(mode: str, seed: int) -> Case:
    c = Case("reorder", mode, seed)
    c.boot([S1, S2, S3])
    c.advance(2_000)
    room = c.room()
    c.post(120, lambda: c.srv.reorder(room.code, c.host.uid, ["s3", "s2", "s1"]))
    c.advance(5_000)
    c.expect(c.cur_key() == S1.key, f"排序后当前曲目不变，实际 {c.cur_key()}")
    c.expect(c.room().index == 2, f"当前曲目索引应跟着走，实际 {c.room().index}")
    c.expect(all(x.player.key == S1.key for x in c.all_clients()), "排序不该让任何人换歌")
    return c


def case_invite(mode: str, seed: int) -> Case:
    c = Case("invite", mode, seed)
    c.boot([S1, S2])
    c.advance(2_000)
    room = c.room()
    c.m3 = c._new_client("成员3")
    c.post(100, lambda: c.srv.invite(room.code, c.host.uid, c.m3.uid, c.now))
    c.advance(300)
    c.expect(c.m3.uid in c.room().invites, "邀请应写进房间")
    c.m3.join(room.code)
    ok = c.wait_align(c.cur_key(), 6_000)
    c.expect(ok and c.m3.player.key == c.cur_key(), "新成员进房应对齐当前曲目")
    c.expect(len(c.room().members) == 4, "房间应有 4 人")
    return c


def case_transfer(mode: str, seed: int) -> Case:
    c = Case("transfer", mode, seed)
    c.boot([S1, S2, S3])
    c.advance(2_000)
    room, code = c.room(), c.host.code
    c.post(100, lambda: c.srv.transfer(code, c.host.uid, c.m1.uid))
    c.advance(2_000)
    c.expect(c.room().host_uid == c.m1.uid, "房主应移交给成员1")
    # 新房主（成员1）现在能切歌
    c.post(150, lambda: c.srv.skip(code, c.m1.uid, 1, c.now))
    ok = c.wait_align(S2.key, 8_000)
    c.expect(ok, f"新房主切歌应生效，实际 房间={c.cur_key()} 成员1={c.m1.player.key}")
    c.expect(c.cur_key() == S2.key, f"房间应到第二首，实际 {c.cur_key()}")
    return c


def case_rapid(mode: str, seed: int) -> Case:
    c = Case("rapid", mode, seed)
    c.boot([S1, S2, S3, S4])
    c.advance(2_000)
    for idx in (1, 2, 3):
        c.user_skip(idx)
        c.advance(250)
    ok = c.wait_align(S4.key, 8_000)
    c.expect(ok, f"连点三次后应停在第 4 首，实际 房主={c.host.player.key} 房间={c.cur_key()}")
    c.expect(c.cur_key() == S4.key, f"房间应停在第 4 首，实际 {c.cur_key()}")
    c.advance(4_000)
    c.expect(c.cur_key() == S4.key, f"稳定后不该回跳，实际 {c.cur_key()}")
    return c


def case_flaky(mode: str, seed: int) -> Case:
    c = Case("flaky", mode, seed)
    c.boot([S1, S2, S3])
    c.advance(2_000)
    c.m2.online = False                        # 掉线
    c.user_skip(1)
    c.wait_align(S2.key, 5_000)
    c.advance(8_000)
    c.expect(c.m1.player.key == S2.key, "在线成员应正常跟歌")
    c.m2.online = True                         # 回来
    c.m2.next_tick = c.now
    ok = c.wait_align(S2.key, 8_000)
    c.expect(ok and c.m2.player.key == S2.key, f"掉线成员回来应对齐，实际 {c.m2.player.key}")
    c.advance(6_000)
    online = [m["online"] for m in c.srv.view(c.room().code, c.host.uid, c.now)["members"]]
    c.expect(all(online), "所有人都在线时 online 应为 true")
    return c


def case_chat(mode: str, seed: int) -> Case:
    c = Case("chat", mode, seed)
    c.boot([S1])
    c.advance(1_000)
    room = c.room()
    c.post(100, lambda: c.srv.chat(room.code, c.m1.uid, "这首好听", c.now))
    c.advance(1_000)
    view = c.srv.view(room.code, c.m2.uid, c.now)
    c.expect(len(view["chat"]) == 1 and view["chat"][0]["text"] == "这首好听", "房内聊天应能收到")
    c.expect(view["chatSeq"] == 1, "chatSeq 应递增")
    c.expect(c.cur_key() == S1.key, "聊天不该影响播放")
    return c


def case_stats(mode: str, seed: int) -> Case:
    c = Case("stats", mode, seed)
    c.boot([S1, S2, S3])
    c.advance(20_000)
    room = c.room()
    c.expect(room.total_duration > 0, f"累计收听时长应 >0，实际 {room.total_duration}")
    c.expect(room.total_count >= 1, f"切歌次数应 >=1，实际 {room.total_count}")
    c.expect(all(room.member_seconds.get(m, 0) > 0 for m in room.members),
             f"每个成员都应有收听秒数，实际 {room.member_seconds}")
    view = c.srv.view(room.code, c.host.uid, c.now)
    c.expect(view["stats"]["totalDuration"] == room.total_duration, "视图里的累计时长应一致")
    c.expect(bool(view["stats"]["rank"]), "排行不应为空")
    c.user_skip(2)
    c.advance(4_000)
    c.expect(c.room().total_count >= 2, f"切歌后次数应增加，实际 {c.room().total_count}")
    return c


CASES = {
    "switch": case_switch,
    "natural": case_natural,
    "jump": case_jump,
    "member-add": case_member_add,
    "member-play": case_member_play,
    "host-pause": case_host_pause,
    "remove": case_remove,
    "reorder": case_reorder,
    "invite": case_invite,
    "transfer": case_transfer,
    "rapid": case_rapid,
    "flaky": case_flaky,
    "chat": case_chat,
    "stats": case_stats,
}

TITLES = {
    "switch": "房主点下一首：全房跟上且不回跳",
    "natural": "房主自然播完自动接下一首",
    "jump": "房主直接点第三首",
    "member-add": "成员加歌不打断当前",
    "member-play": "成员被暂停后自动跟回播放",
    "host-pause": "房主暂停/播放传导全房",
    "remove": "删掉正在播的这首",
    "reorder": "拖动排序不打断当前",
    "invite": "邀请好友进房并对齐",
    "transfer": "房主移交后新房主能切歌",
    "rapid": "连续快速切歌",
    "flaky": "成员掉线重连",
    "chat": "房内聊天",
    "stats": "收听时长/切歌次数/排行",
}


def main() -> int:
    ap = argparse.ArgumentParser(description="一起听全场景仿真")
    ap.add_argument("--legacy", action="store_true", help="复现 0.7.77 线上逻辑（界面不换播放器）")
    ap.add_argument("--only", default="", help="只跑某几个场景，逗号分隔")
    ap.add_argument("--trace", default="", help="打印指定场景的时间线")
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()

    mode = "legacy" if args.legacy else "fixed"
    names = [n for n in CASES if not args.only or n in args.only.split(",")]

    print(f"一起听仿真 · 模式={'0.7.77 旧逻辑' if mode == 'legacy' else '修复后逻辑'} · seed={args.seed}")
    print("-" * 78)
    failed = 0
    globals()["TRACE_SCENARIO"] = args.trace
    for name in names:
        c = CASES[name](mode, args.seed)
        if not c.fails:
            print(f"[PASS] {name:<12} {TITLES[name]}")
        else:
            failed += 1
            print(f"[FAIL] {name:<12} {TITLES[name]}")
            for f in c.fails:
                print(f"        - {f}")
    print("-" * 78)
    print(f"{len(names) - failed}/{len(names)} 通过" +
          ("，全部正常" if not failed else f"，{failed} 个场景有问题"))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
