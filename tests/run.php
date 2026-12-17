<?php
declare(strict_types=1);
$packageAutoload=dirname(__DIR__). '/vendor/autoload.php';if(is_file($packageAutoload))require $packageAutoload;
$roots=['Pam\\Native\\Video\\'=>dirname(__DIR__).'/src/','Pam\\Native\\'=>dirname(__DIR__,2).'/../pam-native/packages/native/src/'];spl_autoload_register(static function(string$c)use($roots):void{foreach($roots as$p=>$r)if(str_starts_with($c,$p)){$f=$r.str_replace('\\','/',substr($c,strlen($p))).'.php';if(is_file($f))require$f;return;}});
use Pam\Native\Internal\BinaryValue;use Pam\Native\Internal\Wire;use Pam\Native\PropKey;use Pam\Native\UI\CustomView;use Pam\Native\Video\VideoDrmConfiguration;use Pam\Native\Video\VideoDrmScheme;use Pam\Native\Video\VideoPlayer;use Pam\Native\Video\VideoResizeMode;
$tests=[];$test=static function(string$n,Closure$f)use(&$tests):void{$tests[$n]=$f;};
$test('builds a renderable native player',static function():void{$player=VideoPlayer::make('https://cdn.example.test/master.m3u8')->autoPlay()->loop()->volume(.7)->resizeMode(VideoResizeMode::Cover)->progressEvery(250);if($player->toElement()::class!==CustomView::class)throw new RuntimeException('not a native custom view');});
$test('builder remains immutable',static function():void{$base=VideoPlayer::make('media/a.mp4');$changed=$base->autoPlay();if($base===$changed)throw new RuntimeException('builder mutated');});
$test('passes external subtitle URL to the native host without mutating the builder', static function(): void {
    $base = VideoPlayer::make('https://cdn.example.test/movie.m3u8');
    $subtitle = 'https://cdn.example.test/subtitles/pt-BR.vtt';
    $configured = $base->subtitle($subtitle);
    $encoded = $configured->toElement()->properties()[PropKey::HostProperties->value] ?? null;
    $original = $base->toElement()->properties()[PropKey::HostProperties->value] ?? null;
    if (!$encoded instanceof BinaryValue || !$original instanceof BinaryValue) {
        throw new RuntimeException('native host properties are missing');
    }
    $values = Wire::decodeMap($encoded->bytes);
    $baseValues = Wire::decodeMap($original->bytes);
    if (($values['subtitle'] ?? null) !== $subtitle || ($values['source'] ?? null) !== 'https://cdn.example.test/movie.m3u8') {
        throw new RuntimeException('external subtitle was not sent to the native host');
    }
    if (array_key_exists('subtitle', $baseValues)) {
        throw new RuntimeException('external subtitle mutated the original builder');
    }
});
$test('rejects insecure and invalid sources',static function():void{foreach(['http://example.test/a.mp4','']as$source){try{VideoPlayer::make($source);throw new RuntimeException('invalid source accepted');}catch(InvalidArgumentException){}}});
$test('builds bounded cross-platform DRM contracts',static function():void{$drm=new VideoDrmConfiguration(VideoDrmScheme::Widevine,'https://license.example.test/widevine','Bearer opaque');$player=VideoPlayer::make('https://cdn.example.test/protected.mpd')->drm($drm)->playbackRate(1.25)->preferredPeakBitRate(8_000_000)->preferredForwardBuffer(15_000);if($player->toElement()::class!==CustomView::class)throw new RuntimeException('DRM player is not a native custom view');});
$test('requires complete FairPlay configuration',static function():void{try{new VideoDrmConfiguration(VideoDrmScheme::FairPlay,'https://license.example.test/fps');throw new RuntimeException('invalid FairPlay configuration accepted');}catch(InvalidArgumentException){}});
$test('tests Android with the Media3 version applications build with',static function():void{
    $root = dirname(__DIR__);
    $manifest = json_decode((string) file_get_contents($root.'/pam-native.plugin.json'), true, 16, JSON_THROW_ON_ERROR);
    preg_match_all('/implementation\("(androidx\.media3:[^"]+)"\)/', (string) file_get_contents($root.'/android/build.gradle.kts'), $harness);
    $android = is_array($manifest) ? ($manifest['android'] ?? null) : null;
    if ($harness[1] === [] || !is_array($android) || $harness[1] !== ($android['dependencies'] ?? null)) {
        throw new RuntimeException('android/build.gradle.kts and pam-native.plugin.json declare different Media3 dependencies');
    }
});
$failed=0;foreach($tests as$n=>$f){try{$f();fwrite(STDOUT,"PASS $n\n");}catch(Throwable$e){$failed++;fwrite(STDERR,"FAIL $n: {$e->getMessage()}\n");}}fwrite(STDOUT,count($tests)." tests, $failed failures\n");exit($failed?1:0);
