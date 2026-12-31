"""Loopback-only test data for DriveChecks. Never use a real account.

On a disposable emulator, use adb reverse tcp:18763 tcp:18763 and sign in
at http://127.0.0.1:18763 with dummy input. Default: ffmpeg + local-library.
For StreamChecks run once per fresh server, using only the project's test tone:
python library_fixture.py --media-dir /path/to/fn22-files --stall-segment 4 --stall-seconds 55
Refresh the home page. Segment 04 (40-50 s) and retries share one deadline.
For the separate startup delay experiment use --stall-seconds 15 alone.
GET /_fixture/status reports aggregate request counts, never credentials.
"""
import argparse
from collections import Counter
from threading import Lock
import time
import json
import re
import struct
import subprocess
import zlib
import tempfile
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit


def guid(i):
    return str(uuid.UUID(int=i + 1000))


user = dict(guid=guid(99), userGUID=guid(99), username='drive', name='Drive',
            nickname='Drive', isAdmin=True, role='admin', id=1,
            userToken=str(uuid.uuid4()), avatar='', isEnabled=True)
def album_cover(left, right):
    # Two solid halves provide stable screenshot probes even after Flutter resizes the PNG.
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))

    row = b'\0' + bytes.fromhex(left) * 128 + bytes.fromhex(right) * 128
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 256, 256, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(row * 256)) + chunk(b'IEND', b''))


covers = {guid(60 + i): album_cover(*colors) for i, colors in enumerate([
    ('1754bc', 'ff9e35'), ('108a79', 'ef4678'), ('652bb3', '54cbe9'), ('ab3829', 'ccdf50')])}
albums = []
for i, name in enumerate(['沿海日记', '天际线', '归途', '夏日航线']):
    artist = dict(name=['旅人', '北岸乐队', '贺川', '南风'][i], guid=guid(20 + i))
    albums.append(dict(name=name, title=name, guid=guid(30 + i), albumGUID=guid(30 + i),
                       artists=[artist], artist=artist['name'], albumArtists=[artist], coverId=guid(60 + i),
                       trackCount=4, count=4, isFavorite=False, duration=720000, year=2025 - i))

tracks = []
for i, name in enumerate(['暮色公路', '海岸线', '沿海日记', '潮汐', '北岸来信', '山海之间',
                          '余晖', '风的去向', '晚霞', '灯塔', '渡口', '夜行列车', '启程', '雾中的桥', '清晨', '海风']):
    album = albums[i % 4]
    tracks.append(dict(guid=guid(i), trackGUID=guid(i), title=name, artists=album['artists'],
                       album=album, artist=album['artist'], albumName=album['name'], duration=180000,
                       albumGUID=album['guid'], trackNumber=i // 4 + 1, discNumber=1,
                       coverId=guid(i), isFavorite=False, hasLyric=i < 2, path=f'/fixture/{i}.mp3',
                       audioSpec=dict(format='mp3', duration=180000, size=2880044, bitRate=128000,
                                      sampleRate=44100, channel=2, channels=2, codec='mp3', bitDepth=16)))
playlists = [dict(name=name, guid=guid(40+i), playlistGUID=guid(40+i), coverId=guid(i),
                  trackCount=16, count=16, description='本地测试歌单', user=user, creator=user, isFavorite=False)
             for i, name in enumerate(['沿海自驾', '落日时分榜', '通勤路上', '周末出发'])]


def response(path, query):
    if path.endswith('/lyric/list'):
        track = parse_qs(query).get('trackGUID', [''])[0]
        if track not in (guid(0), tracks[1]['guid']):
            return dict(list=[])
        marker = 'A' if track == guid(0) else 'B'
        text = '\n'.join(f'[00:{s:02d}.00]测试字幕 {marker}{s:02d}' for s in range(0, 60, 2))
        if marker == 'B':
            # Server returns the lyric ID, not the track ID. Dates are numeric seconds.
            text = text.replace('测试字幕 B', '测试字幕 B新版')
            now = int(time.time())
            def version(n, source, content):
                return dict(guid=guid(n), source=source, content=content, offset=0,
                            isLRC=True, createdAt=now, updatedAt=now)
            return dict(preferred=guid(81), list=[version(82, 1, text.replace('字幕', '备选')),
                                                   version(81, 2, text)])
        return dict(preferred=guid(80), list=[dict(guid=guid(80), trackGUID=track, content=text, offset=0)])
    if path.endswith('/playlist/detail'):
        return next((row for row in playlists if row['guid'] in query), playlists[0])
    if path.endswith('/track/transcode'):
        url = '/music/api/v1/track/fn22index.m3u8'
        return dict(url=url, path=url, streamUrl=url, sessionId=guid(75), status='ready',
                    id=guid(75), guid=guid(75), transcode=False, needTranscode=False, format='mp3')
    if path.endswith(('/track/metadata', '/track/audio-info', '/track/detail')):
        return next((t for t in tracks if t['guid'] in query), tracks[0])
    artist_album = next((a for a in albums if a['artists'][0]['guid'] in query), None)
    if path.endswith('/artist/detail'):
        item = artist_album or albums[0]
        return dict(item['artists'][0], coverId=item['coverId'], albumCount=1, trackCount=4,
                    isFavorite=False, albums=[item], tracks=[t for t in tracks if t['albumGUID'] == item['guid']])
    album = next((a for a in albums if a['guid'] in query), None)
    if path.endswith('/album/detail'):
        album = album or albums[0]
        return dict(album, tracks=[t for t in tracks if t['albumGUID'] == album['guid']])
    if any(s in path for s in ('/list', '/search/', 'batch-detail', '/recent', '/album/track', '/track/album',
                              '/artist/track', '/artist/album', '/playlist/track')):
        rows = []
        term = parse_qs(query).get('q', [''])[0].lower()
        if '/search/' in path and term == 'nomatch229':
            return dict(list=[], total=0, totalCount=0, page=1, size=50)
        if '/search/artist' in path and term == 'drive':
            rows = [dict(a['artists'][0], coverId=a['coverId'], albumCount=1, trackCount=4) for a in albums]
        elif '/search/album' in path and term == 'drive':
            rows = albums
        elif path.endswith(('/playlist/list-track', '/playlist/track', '/playlist/track/list')):
            rows = tracks
        elif path.endswith(('/artist/list-track', '/artist/track', '/artist/track/list')) or ('/track/' in path and artist_album):
            rows = [t for t in tracks if t['albumGUID'] == (artist_album or albums[0])['guid']]
        elif path.endswith(('/artist/list-album', '/artist/album', '/artist/album/list')) or ('/album/' in path and artist_album):
            rows = [artist_album or albums[0]]
        elif '/playlist/' in path or '/search/playlist' in path:
            rows = playlists
        elif '/album/track' in path or '/album/list-track' in path or '/track/' in path:
            rows = [t for t in tracks if not album or t['albumGUID'] == album['guid']]
        elif '/album/' in path or '/search/album' in path or 'recent-album' in path:
            q = parse_qs(query).get('q', [''])[0].lower()
            rows = [a for a in albums if q in (a['name'] + a['artist']).lower()]
        elif '/search/track' in path or '/favorite-track/' in path:
            rows = tracks
        if '/play-history/' in path:
            rows = [tracks[0], tracks[1], tracks[0], *tracks[2:10], tracks[1], *tracks[10:]]
        q = parse_qs(query).get('q', [''])[0].lower()
        if '/search/track' in path and q != 'drive':
            rows = [t for t in tracks if q in (t['title']+t['artist']+t['albumName']).lower()]
        return dict(list=rows, total=len(rows), totalCount=len(rows), page=1, size=50)
    return dict(user, initializationComplete=True, initialized=True, isInitialized=True, state=1,
                user=user, userInfo=user, token=user['userToken'], version='1.1.3', serverVersion='1.1.3',
                appVersion='1.1.3', list=[], total=0, serverName='Drive', deviceId=guid(88),
                deviceName='Drive', serverId=guid(87), serverGUID=guid(87), libraryCount=1,
                trackCount=len(tracks), albumCount=len(albums))


def load_media(root):
    index = 'fn22index.m3u8'
    media = {index: (root / index).read_bytes()}
    lines = media[index].decode('utf-8').splitlines()
    segments = [line for line in lines if line and not line.startswith('#')]
    if (not lines or lines[0] != '#EXTM3U' or lines[-1] != '#EXT-X-ENDLIST'
            or any('URI=' in line for line in lines) or not 3 <= len(segments) <= 100
            or segments != [f'fn22seg{i:02d}.ts' for i in range(len(segments))]):
        raise ValueError('Expected a complete, local fn22 test playlist')
    for name in segments:
        media[name] = (root / name).read_bytes()
        if not media[name]:
            raise ValueError('Empty test segment ' + name)
    return media


class Experiment:
    def __init__(self, seconds, segment=1):
        self.seconds = seconds
        self.target = f'fn22seg{segment:02d}.ts'
        self.lock = Lock()
        self.counts = Counter()
        self.start = time.monotonic()
        self.until = None
        self.tag = uuid.uuid4().hex[:6] if seconds else ''
        if seconds:
            # New UI marker and cache identities for each run, including album detail.
            album = albums[1]
            album['name'] = album['title'] = '天际线' + self.tag
            album['guid'] = album['albumGUID'] = str(uuid.uuid4())
            for track in tracks[1::4]:
                track['title'] += self.tag
                track['guid'] = track['trackGUID'] = str(uuid.uuid4())
                track['albumName'], track['albumGUID'] = album['name'], album['guid']
                track['path'] = '/fixture/' + track['guid'] + '.mp3'

    def request(self, name):
        with self.lock:
            now = time.monotonic()
            self.counts[name] += 1
            count = self.counts[name]
            delay = 0
            if self.seconds and name == self.target:
                if self.until is None:
                    self.until = now + self.seconds
                delay = max(0, self.until - now)
            print(f'fixture request {name} #{count} t={now-self.start:.3f} delay={delay:.3f}', flush=True)
        if delay:
            time.sleep(delay)
            print(f'fixture release {name} #{count} t={time.monotonic()-self.start:.3f}', flush=True)
        return count

    def status(self):
        with self.lock:
            phase = 'ready' if self.until is None else 'holding' if time.monotonic() < self.until else 'released'
            return dict(tag=self.tag, seconds=self.seconds, target=self.target, phase=phase, counts=dict(self.counts))


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        self.close_connection = True
        self.do_GET()

    def do_GET(self):
        url = urlsplit(self.path)
        name = url.path.split('/')[-1]
        experiment = self.server.experiment
        if '/search/' in url.path:
            term = parse_qs(url.query).get('q', [''])[0]
            if term in ('Drive', 'NoMatch229', 'Fail229'):
                experiment.request('search-' + name)
                time.sleep(self.server.search_delay)
                if term == 'Fail229':
                    self.send_error(503)
                    return
        if self.server.playlist_delay and '/playlist/' in url.path and name.startswith('list'):
            experiment.request('playlist-list')
            time.sleep(self.server.playlist_delay)
        if name in ('transcode', 'stream') or name in self.server.media or url.path.endswith('/lyric/list'):
            count = experiment.request(name)
        if url.path == '/_fixture/status':
            payload, mime = json.dumps(experiment.status()).encode(), 'application/json'
        elif '/static/cover' in url.path:
            cover = parse_qs(url.query).get('coverId', [name])[0]
            payload = covers.get(cover) or (Path(__file__).resolve().parents[1] / 'assets/road.png').read_bytes()
            mime = 'image/png'
        elif name in ('stream', 'fn22index.m3u8'):
            payload = self.server.media['fn22index.m3u8']
            mime = 'application/vnd.apple.mpegurl'
        elif re.fullmatch(r'fn22seg[0-9]{2}\.ts', name):
            if name not in self.server.media:
                self.send_error(404)
                return
            payload, mime = self.server.media[name], 'video/mp2t'
        else:
            data = response(url.path, url.query)
            if experiment.tag and url.path.endswith('/track/transcode'):
                playlist = f'/music/api/v1/track/{experiment.tag}/{count}/fn22index.m3u8'
                data.update(url=playlist, path=playlist, streamUrl=playlist)
            payload = json.dumps(dict(code=0, msg='success', message='success', data=data)).encode()
            mime = 'application/json'
        self.send_response(200)
        self.send_header('Content-Type', mime)
        self.send_header('Content-Length', str(len(payload)))
        self.send_header('Cache-Control', 'no-store')
        try:
            self.end_headers()
            self.wfile.write(payload)
        except ConnectionError:
            if name in self.server.media:
                print('fixture client disconnected', name, flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=18763, help='loopback port for an independent emulator')
    parser.add_argument('--media-dir', type=Path, help='directory containing fn22index.m3u8 and all test segments')
    parser.add_argument('--stall-segment', type=int, default=1, help='zero-based segment index (4 for StreamChecks)')
    parser.add_argument('--stall-seconds', type=int, default=0, help='delay selected segment once (55 for StreamChecks)')
    parser.add_argument('--playlist-delay', type=int, default=0, choices=range(0, 11),
                        help='seconds before serving playlist rows (use 4 with voice-chart)')
    parser.add_argument('--search-delay', type=int, default=0, choices=range(0, 12))
    args = parser.parse_args()
    if not 0 <= args.stall_seconds <= 60:
        parser.error('stall must be within 0..60 seconds')
    if args.media_dir:
        media = load_media(args.media_dir)
    else:
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(['ffmpeg', '-loglevel', 'error', '-f', 'lavfi', '-i', 'sine=frequency=440:duration=180',
                            '-filter:a', 'volume=0.01', '-ac', '2', '-c:a', 'aac', '-b:a', '128k', '-f', 'hls',
                            '-hls_list_size', '0', '-hls_time', '10', '-hls_segment_filename', 'fn22seg%02d.ts',
                            'fn22index.m3u8'], cwd=tmp, check=True)
            media = load_media(Path(tmp))
    if f'fn22seg{args.stall_segment:02d}.ts' not in media:
        parser.error('stall segment missing from playlist')
    if args.stall_seconds and args.stall_segment == 4:
        durations = re.findall(rb'^#EXTINF:([\d.]+)', media['fn22index.m3u8'], re.M)
        if 'fn22seg05.ts' not in media or len(durations) < 6 or any(abs(float(d)-10) > .1 for d in durations[:5]):
            parser.error('StreamChecks needs five 10-second segments and a following segment')
    with ThreadingHTTPServer(('127.0.0.1', args.port), Handler) as server:
        server.media = media
        server.search_delay = args.search_delay
        server.playlist_delay = args.playlist_delay
        server.experiment = Experiment(args.stall_seconds, args.stall_segment)
        print('fixture ready', len(media)-1, 'segments', server.experiment.status(), flush=True)
        server.serve_forever()
