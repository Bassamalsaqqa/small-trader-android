<?php

declare(strict_types=1);

require_once __DIR__.'/source.php';

// Test support only. No framework boot or socket without explicit slot assignment.
$root = realpath((string) getenv('PAIRED_BACKEND_ROOT'));
$rawSha = getenv('PAIRED_BACKEND_SHA');
$sha = $rawSha;
if (!is_string($sha) || preg_match('/\A[0-9a-f]{40}\z/', $sha) !== 1) {
    throw new RuntimeException('PAIRED_BACKEND_SHA must be an explicit 40-character lowercase git commit SHA.');
}
if (!$root || getenv('PAIRED_OWNED_SLOT') !== '3342' || getenv('PAIRED_EXECUTE') !== 'synthetic-only') {
    throw new RuntimeException('Assign owned slot 3342 and explicit synthetic-only execution first.');
}
$head = pairedGitOutput($root, 'rev-parse HEAD');
if ($head !== $sha || pairedGitOutput($root, 'status --porcelain --untracked-files=no') !== '') {
    throw new RuntimeException('Backend source pin or tracked cleanliness mismatch.');
}
$android = dirname(__DIR__, 2);
$androidSha = getenv('PAIRED_ANDROID_SHA');
if (!is_string($androidSha) || preg_match('/\A[0-9a-f]{40}\z/', $androidSha) !== 1) {
    throw new RuntimeException('PAIRED_ANDROID_SHA must be an explicit 40-character lowercase git commit SHA.');
}
$androidHead = pairedGitOutput($android, 'rev-parse HEAD');
if ($androidHead !== $androidSha || pairedGitOutput($android, 'status --porcelain --untracked-files=no') !== '') {
    throw new RuntimeException('Android source pin or tracked cleanliness mismatch.');
}
require $root.'/vendor/autoload.php';
use Tests\Support\DisposableMariaDbSchema;
use Symfony\Component\Process\Process;

umask(0077);
$dir = sys_get_temp_dir().'/paired-'.bin2hex(random_bytes(12));
mkdir($dir, 0700);
$writeArtifact = static function (string $name, string $contents) use ($dir): void {
    if (file_put_contents($dir.'/'.$name, $contents) !== strlen($contents)) {
        throw new RuntimeException('Unable to preserve complete paired evidence.');
    }
};
$schema = null;
$server = null;
$succeeded = false;
try {
    putenv('APP_ENV=testing');
    $dbSettings = DisposableMariaDbSchema::testSettings();
    if ($dbSettings['HOST'] !== '127.0.0.1' || $dbSettings['PORT'] !== '3342') {
        throw new RuntimeException('Paired slot requires explicit local MariaDB host and port 3342.');
    }
    $probe = @stream_socket_server('tcp://127.0.0.1:18400', $errno, $error);
    if (!$probe) { throw new RuntimeException('Loopback port already owned; refusing reuse.'); }
    fclose($probe);
    $schema = DisposableMariaDbSchema::create();
    $schema->migrate();
    $env = $schema->environment() + [
        'APP_KEY' => 'base64:'.base64_encode(random_bytes(32)),
        'LOG_CHANNEL' => 'stderr',
        // Explicit synthetic-only process-local flags; checkout .env is never loaded and production defaults stay off.
        'MOBILE_API_ENABLED' => 'true', 'MOBILE_MERCHANT_API_ENABLED' => 'true',
        'MOBILE_V2_API_ENABLED' => 'true', 'MOBILE_V2_CASH_SLICE_ENABLED' => 'true',
        'MOBILE_V2_OFFLINE_SALES_ENABLED' => 'true',
        'PAIRED_HTTP_NONCE' => bin2hex(random_bytes(24)),
        'PAIRED_PRIVATE_DIR' => $dir,
        'PAIRED_BACKEND_ROOT' => $root,
        'PAIRED_BACKEND_SHA' => $sha,
        'PAIRED_ANDROID_SHA' => $androidSha,
    ];
    $assistant = getenv('PAIRED_ASSISTANT') === 'synthetic-only';
    $workPin = getenv('PAIRED_ASSISTANT_WORKFLOWS');
    if ($workPin !== false && (!$assistant || $workPin !== 'c34fe5ae2fe23081323f69f4c886e80bf0ed73e9043da74e47ea952ca518f2e3')) {
        throw new RuntimeException('Unsupported cash workflow contract.');
    }
    $recordPin = getenv('PAIRED_ASSISTANT_RECORDS');
    if ($recordPin !== false && ($workPin === false || $recordPin !== 'e15f1ae38ced251d53420642149c23e34f63f5f21693b43297f8017bddab4da3')) {
        throw new RuntimeException('Unsupported records contract or missing cash workflows.');
    }
    $updatePin = getenv('PAIRED_ASSISTANT_UPDATES');
    if ($updatePin !== false && ($recordPin === false || $updatePin !== 'fcbea43579eb31425353c8f5f1a7f897297d918f6672f1a10c6f5a1fbf9e27c8')) {
        throw new RuntimeException('Unsupported updates contract or missing records profile.');
    }
    $catalogPin = getenv('PAIRED_ASSISTANT_CATALOG');
    $draftPin = getenv('PAIRED_ASSISTANT_DRAFTS');
    if (($draftPin !== false || $catalogPin !== false) && ($updatePin === false
        || $catalogPin !== '73c089a8a403f0c75605aa73916525c730ea280ba2db7ba5854f9adad1d5dc91'
        || $draftPin !== 'd9b4c173698267625f5667c196155ca12031814a2c536a1aeef25f3256ffe900')) {
        throw new RuntimeException('Unsupported edits profiles or missing prerequisite.');
    }
    $optional = [];
    foreach (['directories' => '0155098c5c687ca1bc9edb90a95576196e342a7f09dbd610b44c4660615971c4',
        'quotes' => '2181bbd3d1cdf0c37ee4c442ecd13f00ce551e29ba26c27f68c1f446136e05de',
        'purchases' => 'd97916bb64be6d1ac1d6667471ae9a2eba8a846b124c4e335d1695c715a9b251'] as $name => $hash) {
        $active = getenv('PAIRED_ASSISTANT_'.strtoupper($name));
        if ($active !== false) {
            if ($draftPin === false || $active !== $hash) {
                throw new RuntimeException('Unsupported extended contract or missing prerequisite.');
            }
            $optional[$name] = $hash;
        }
        $env['ASSISTANT_'.strtoupper($name).'_ENABLED'] = $active === false ? 'false' : 'true';
    }
    if ($optional && count($optional) !== 3) {
        throw new RuntimeException('Incomplete extended pairing.');
    }
    $postingPins = [
        'amendments' => 'cac1c9481e4265e2aff813a385ab3f8518acef42c020e8b76e1ac9fb03b44eec',
        'inventory' => '3d008eafb9ee7f959ea48643a767c6429854807a08d858d3fd58ab924b789f50',
        'corrections' => 'd1b42f11c80128f3ba54968025ac3fdeeb883e1c4a48fd2681f00943053460c4',
        'openings' => '4b1bbdcc03a16c0d0066612cd334a60950d3f803ef1dd2d08a9b494dd002a7c2',
        'posting' => '7316f2e5d51b496cefad60ff1bd145b6bca7dd77f1c542ceff2f3c4001d65fa8',
        'receiving' => '3493758be785befae5e99bfd27b48d2491b3a87995c1d6146c068e5f3d362152',
    ];
    $posting = getenv('PAIRED_ASSISTANT_POSTING') !== false;
    foreach ($postingPins as $name => $hash) {
        $active = getenv('PAIRED_ASSISTANT_'.strtoupper($name));
        if ($posting ? (!$optional || $active !== $hash) : $active !== false) {
            throw new RuntimeException('Unsupported posting contract or missing prerequisite.');
        }
        $env['ASSISTANT_'.strtoupper($name).'_ENABLED'] = $posting ? 'true' : 'false';
    }
    if ($posting) {
        $optional += $postingPins;
    }
    $staffPair = getenv('PAIRED_ASSISTANT_STAFF') !== false;
    $staffPins = [
        'staff' => '6aa6e49bacb60a2e503b2915cc0146bc63f4281d124ab204563fa8d1e4ae550a',
        'payroll' => 'c9484d0c837aff65b686108d50b8ffd837b2d0d570eab9256b7e073ecd9a0d1c',
        'payroll_reversals' => '669d385ea5d59c73570c327d779b085c11b4efa3e3c37939e196a0983ff0aa05',
        'statements' => '024c7361aa47cb1122e121a245a0119d3644da8d34f61d29d19af53992a21bc6',
        'staff_reports' => 'd1238eece450ab7c1422d8c265f7f6ded21603f8da3d8cddf8a51ae28c4bd9ee',
    ];
    foreach ($staffPins as $name => $hash) {
        $active = getenv('PAIRED_ASSISTANT_'.strtoupper($name));
        if ($staffPair ? (!$posting || $active !== $hash) : $active !== false) {
            throw new RuntimeException('Incomplete staff pairing or unsupported profile.');
        }
        $env['ASSISTANT_'.strtoupper($name).'_ENABLED'] = $staffPair ? 'true' : 'false';
    }
    if ($staffPair) {
        $optional += $staffPins;
        $env['AI_ASSISTANT_ENABLED'] = $env['AI_QUESTIONS_ENABLED'] = 'true';
    }
    $sharingPin = getenv('PAIRED_ASSISTANT_SHARING');
    if ($sharingPin !== false) {
        if (!$staffPair || $sharingPin !== '07d59cf78707f4dc29380ec4d7c8df6f2ca2997ac68dfb82ac0efcaf74245e19') {
            throw new RuntimeException('Unsupported synthetic sharing profile.');
        }
        $optional['sharing'] = $sharingPin;
    }
    $returnsPair = getenv('PAIRED_ASSISTANT_RETURNS') !== false;
    foreach ([
        'returns' => 'e3a2d829ae97bd427099e5fb0186c6a15cb624e06ad86bff42c8302953ba6595',
        'stock_openings' => '2b486650a84ff4c6b0db0beb7dc823154f4039c31c6331c1514956fa80bb87d3',
    ] as $name => $hash) {
        $active = getenv('PAIRED_ASSISTANT_'.strtoupper($name));
        if ($returnsPair ? ($sharingPin === false || $active !== $hash) : $active !== false) {
            throw new RuntimeException('Incomplete inventory pairing or unsupported profile.');
        }
        if ($returnsPair) {
            $optional[$name] = $hash;
        }
        $env['ASSISTANT_'.strtoupper($name).'_ENABLED'] = $returnsPair ? 'true' : 'false';
    }
    $env['ASSISTANT_PURCHASE_RETURNS_ENABLED'] = $returnsPair ? 'true' : 'false';
    $followUp = getenv('PAIRED_ASSISTANT_FOLLOW_UP');
    if ($followUp !== false) {
        if (!$returnsPair || $followUp !== '1') {
            throw new RuntimeException('Expected complete synthetic pairing for sales follow-ups.');
        }
        $env['PAIRED_ASSISTANT_FOLLOW_UP'] = '1';
    }
    $aliasPin = getenv('PAIRED_ASSISTANT_ALIASES');
    if ($aliasPin !== false) {
        if ($followUp !== '1' || $aliasPin !== '0b7da4e91314fae8d0888bf7384bc61c8fcd8846e2dfa23cb374554f3f95e48f') {
            throw new RuntimeException('Expected complete synthetic pairing for shortcuts.');
        }
        $optional['aliases'] = $aliasPin;
    }
    $env['ASSISTANT_ALIASES_ENABLED'] = $aliasPin === false ? 'false' : 'true';
    $clarifications = getenv('PAIRED_ASSISTANT_CLARIFICATIONS');
    if ($clarifications !== false) {
        if ($aliasPin === false || $clarifications !== '24736cb06dd9b32e9ccee86ee547d497b3e945e09289f55d83afc77af0b65232') {
            throw new RuntimeException('Expected complete synthetic pairing for clarifications.');
        }
        $optional['clarifications'] = $clarifications;
    }
    $lifecycle = getenv('PAIRED_ASSISTANT_PURCHASE_LIFECYCLE');
    if ($lifecycle !== false) {
        if ($clarifications === false || $lifecycle !== 'f412674d8f965ac00da84e816607bd15e04f47d75706abafca77723aa6a624de') {
            throw new RuntimeException('Purchase deletion requires the full pinned Assistant scenario.');
        }
        $folder = '/contracts/assistant/receipt_lifecycle/v2/';
        foreach (['README.md', 'manifest.sha256', 'lifecycle.json'] as $name) {
            if (!is_file($root.$folder.$name) || file_get_contents($root.$folder.$name) !== file_get_contents($android.$folder.$name)) {
                throw new RuntimeException('Purchase lifecycle contracts differ.');
            }
        }
        (new Process(['python3', '-OB', 'tools/validate-assistant-receipt-lifecycle.py'], $android))->mustRun();
        $env['PAIRED_ASSISTANT_PURCHASE_LIFECYCLE'] = $lifecycle;
    }
    $profilePin = getenv('PAIRED_ASSISTANT_PROFILES');
    if ($profilePin !== false && (!$assistant || $profilePin !== '9c8ec2712748f4ad8c53d2cc4622fa32fca835b8d9c4c7cc170f0d2ee6920b0f')) {
        throw new RuntimeException('Unsupported Assistant pairing profile.');
    }
    if ($assistant) {
        $manifest = getenv('PAIRED_ASSISTANT_MANIFEST');
        if ($manifest !== '49b107fe2a3951c4a4a1f0c55d8d3c8f3db44bd1951d7c423085ab6584f05877'
            || pairedGitOutput($root, 'status --porcelain') !== '' || pairedGitOutput($android, 'status --porcelain') !== '') {
            throw new RuntimeException('Assistant pairing requires clean sources and explicit protocol pin.');
        }
        (new Process(['python3', '-B', 'tools/validate-assistant-contract.py', '--peer', $root.'/contracts/assistant/v1'], $android))->mustRun();
        foreach (['profiles' => $profilePin, 'workflows' => $workPin, 'records' => $recordPin, 'updates' => $updatePin,
            'catalog' => $catalogPin, 'drafts' => $draftPin] + $optional as $extension => $pin) {
            if ($pin === false) {
                continue;
            }
            $folder = '/contracts/assistant/'.$extension.'/v1/';
            $files = [$extension.'.json', 'examples.json', 'README.md', 'manifest.sha256'];
            if (in_array($extension, ['openings', 'posting', 'receiving'], true)) {
                $files[] = 'openapi.json';
            }
            if ($extension === 'returns') {
                $files[] = 'purchase-examples.json';
            }
            foreach ($files as $name) {
                if (!is_file($root.$folder.$name) ||
                    file_get_contents($root.$folder.$name) !== file_get_contents($android.$folder.$name)) {
                    throw new RuntimeException('Account and Android extension contracts differ.');
                }
            }
            (new Process(['python3', '-OB', 'tools/validate-assistant-'.str_replace('_', '-', $extension).'.py'], $android))->mustRun();
            $env['PAIRED_ASSISTANT_'.strtoupper($extension)] = $pin;
        }
        $env['ASSISTANT_CATALOG_ENABLED'] = $catalogPin === false ? 'false' : 'true';
        $env['ASSISTANT_DRAFTS_ENABLED'] = $draftPin === false ? 'false' : 'true';
        $env['ASSISTANT_UPDATES_ENABLED'] = $updatePin === false ? 'false' : 'true';
        $env['ASSISTANT_RECORDS_ENABLED'] = $recordPin === false ? 'false' : 'true';
        $env['ASSISTANT_WORKFLOWS_ENABLED'] = $workPin === false ? 'false' : 'true';
        $env += ['PAIRED_ASSISTANT' => 'synthetic-only', 'PAIRED_ASSISTANT_MANIFEST' => $manifest,
            'PAIRED_OWNED_SLOT' => '3342', 'ASSISTANT_PLATFORM_ENABLED' => 'true', 'ASSISTANT_PLATFORM_SOURCE' => 'synthetic'];
    }
    $fixture = new Process([PHP_BINARY, __DIR__.'/fixture.php'], $root, $env);
    $fixture->setTimeout(120)->mustRun();
    $router = __DIR__.'/router.php';
    $serverLog = $dir.'/http-server.log';
    $server = new Process(['sh', '-c', 'exec "$1" -S 127.0.0.1:18400 "$2" > "$3" 2>&1', 'sh', PHP_BINARY, $router, $serverLog], $root, $env);
    $server->disableOutput()->start();
    $ready = false;
    for ($i = 0; $i < 50; $i++) {
        if (!$server->isRunning()) { throw new RuntimeException('Owned HTTP listener failed.'); }
        $socket = @fsockopen('127.0.0.1', 18400, $errno, $error, 0.1);
        if ($socket) {
            fclose($socket);
            $body = @file_get_contents('http://127.0.0.1:18400/paired-ready');
            if (is_string($body) && hash_equals($env['PAIRED_HTTP_NONCE'], $body)) { $ready = true; break; }
        }
        usleep(100000);
    }
    if (!$ready) { throw new RuntimeException('Owned listener readiness timeout.'); }
    $android = dirname(__DIR__, 2);
    $junitSource = $android.'/app/build/test-results/testDebugUnitTest/TEST-com.example.data.PairedProductionSaleTest.xml';
    if (is_file($junitSource) && !unlink($junitSource)) {
        throw new RuntimeException('Cannot remove stale paired test evidence.');
    }
    $gradleEnv = array_filter([
        'SMALL_TRADER_FINANCIAL_PILOT_HANDOFF' => $dir.'/handoff.json',
        'PAIRED_BACKEND_SHA' => $sha,
        'PAIRED_ANDROID_SHA' => $androidSha,
        'JAVA_HOME' => getenv('JAVA_HOME') ?: null,
        'ANDROID_HOME' => getenv('ANDROID_HOME') ?: null,
        'JAVA_TOOL_OPTIONS' => '-XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:-TieredCompilation -XX:CICompilerCount=1 -Xss512k',
        'GRADLE_OPTS' => '-Xmx512m -Dorg.gradle.daemon=false',
    ], static fn ($value): bool => is_string($value) && $value !== '');
    $gradleCommand = [
        $android.'/gradlew', '--offline', '--no-build-cache', '--no-daemon', '--no-configuration-cache', '--no-watch-fs', '--max-workers=1',
        '-Dorg.gradle.workers.max=1', '-Dorg.gradle.parallel=false',
        '-Dorg.gradle.jvmargs=-Xmx1536m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:-TieredCompilation -XX:CICompilerCount=1 -Xss512k -Dfile.encoding=UTF-8',
        '-Pkotlin.compiler.execution.strategy=in-process',
        '-Psmalltrader.lowThreadTests=true',
        // Force fresh test execution without rebuilding unchanged compilation dependencies.
        ':app:testDebugUnitTest', '--rerun', '--tests', 'com.example.data.PairedProductionSaleTest',
    ];
    if (is_executable('/usr/bin/taskset')) {
        array_unshift($gradleCommand, '/usr/bin/taskset', '-c', '0,1');
    }
    $test = new Process($gradleCommand, $android, $gradleEnv);
    // Keep private test diagnostics private: never stream HTTP payloads, credentials or intents.
    $test->setTimeout(600)->start();
    // The phone reads the posted row before the independent owner reverses it.
    while ($test->isRunning()) {
        $test->checkTimeout();
        if (is_file($dir.'/reverse.request') && !is_file($dir.'/reverse.done')) {
            $reverse = new Process([PHP_BINARY, __DIR__.'/reverse-expense.php'], $root, $env);
            $reverse->setTimeout(20)->mustRun();
            $writeArtifact('reverse.done', 'reversed');
        }
        usleep(100000);
    }
    $test->wait();
    $testExit = $test->getExitCode() ?? 1;
    $writeArtifact('gradle.log', $test->getOutput().$test->getErrorOutput());
    $junitSource = $android.'/app/build/test-results/testDebugUnitTest/TEST-com.example.data.PairedProductionSaleTest.xml';
    if (is_file($junitSource) && !is_link($junitSource)) {
        if (!copy($junitSource, $dir.'/junit.xml')) {
            throw new RuntimeException('Unable to preserve paired JUnit evidence.');
        }
    }
    fwrite(STDOUT, "PairedProductionSaleTest exit: {$testExit}".PHP_EOL);
    if (!$test->isSuccessful()) { throw new RuntimeException("Paired test failed (exit {$testExit}); private diagnostics retained."); }
    if (!is_file($dir.'/junit.xml')) { throw new RuntimeException('Paired JUnit evidence is missing.'); }
    $junit = simplexml_load_file($dir.'/junit.xml');
    if ($junit === false || (int) $junit['tests'] !== 1 || (int) $junit['skipped'] !== 0 || (int) $junit['failures'] !== 0 || (int) $junit['errors'] !== 0) {
        throw new RuntimeException('Paired JUnit must prove exactly one executed passing scenario.');
    }
    $verify = new Process([PHP_BINARY, __DIR__.'/verify.php'], $root, $env);
    $verify->setTimeout(120)->run();
    $verifyExit = $verify->getExitCode() ?? 1;
    $writeArtifact('verify.log', $verify->getOutput().$verify->getErrorOutput());
    fwrite(STDOUT, "verify.php exit: {$verifyExit}".PHP_EOL);
    if (!$verify->isSuccessful()) { throw new RuntimeException("Paired verification failed (exit {$verifyExit}); private diagnostics retained."); }
    $proof = json_decode($verify->getOutput(), true, flags: JSON_THROW_ON_ERROR);
    foreach (['ils_exclusive', 'jod_inclusive', 'ils_notax'] as $fixtureKey) {
        if (($proof['fixtures'][$fixtureKey]['six_reconciliations_healthy'] ?? null) !== true) {
            throw new RuntimeException('Verifier did not produce complete healthy fixture evidence.');
        }
    }
    if (($proof['foreign_company']['six_reconciliations_healthy'] ?? null) !== true || count($proof['reconciliations'] ?? []) !== 6) {
        throw new RuntimeException('Verifier did not produce complete reconciliation evidence.');
    }
    $pins = ['backend' => $sha, 'android' => $androidSha];
    if ($assistant) {
        // A separate company and test run, only after every ordinary assertion above passed.
        (new Process([PHP_BINARY, __DIR__.'/assistant.php', 'seed'], $root, $env))->setTimeout(120)->mustRun();
        $class = 'com.example.data.mobile.assistant.PairedAssistantTest';
        $report = $android.'/app/build/test-results/testDebugUnitTest/TEST-'.$class.'.xml';
        if (is_file($report) && !unlink($report)) {
            throw new RuntimeException('Cannot remove stale Assistant evidence.');
        }
        $gradleCommand[array_key_last($gradleCommand)] = $class;
        unset($gradleEnv['SMALL_TRADER_FINANCIAL_PILOT_HANDOFF']);
        $gradleEnv['PAIRED_ASSISTANT_HANDOFF'] = $dir.'/assistant.json';
        $test = new Process($gradleCommand, $android, $gradleEnv);
        $test->setTimeout(600)->start();
        $accepted = false;
        $editing = false;
        $extended = false;
        $posted = false;
        $staffReady = false;
        $returnsReady = false;
        $choicesReady = false;
        $baseline = null;
        $deleted = $recovered = false;
        while ($test->isRunning()) {
            $test->checkTimeout();
            if ($updatePin !== false && !$accepted && is_file($dir.'/updates.request')) {
                // Verify all original drafts and master records before mutating the synthetic quotation.
                $before = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'verify'], $root, $env);
                $before->setTimeout(120)->mustRun();
                $writeArtifact('before-updates.json', $before->getOutput());
                $accepted = true;
                $writeArtifact('updates.ready', 'accepted');
            }
            if ($draftPin !== false && $accepted && !$editing && is_file($dir.'/edits.request')) {
                $checkpoint = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'updates'], $root, $env);
                $checkpoint->setTimeout(120)->mustRun();
                $writeArtifact('before-edits.json', $checkpoint->getOutput());
                $editing = true;
                $writeArtifact('edits.ready', 'verified');
            }
            if ($optional && $editing && !$extended && is_file($dir.'/extensions.request')) {
                $proof = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'edits'], $root, $env);
                $proof->setTimeout(120)->mustRun();
                $writeArtifact('before-extensions.json', $proof->getOutput());
                $extended = true;
                $writeArtifact('extensions.ready', 'verified');
            }
            if ($posting && $extended && !$posted && is_file($dir.'/posting.request')) {
                $proof = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'extensions'], $root, $env);
                $proof->setTimeout(120)->mustRun();
                $writeArtifact('before-posting.json', $proof->getOutput());
                $posted = true;
                $writeArtifact('posting.ready', 'verified');
            }
            if ($staffPair && $posted && !$staffReady && is_file($dir.'/staff.request')) {
                $proof = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'posting'], $root, $env);
                $proof->setTimeout(120)->mustRun();
                $writeArtifact('before-staff.json', $proof->getOutput());
                $staffReady = true;
                $writeArtifact('staff.ready', 'verified');
            }
            if ($returnsPair && $staffReady && !$returnsReady && is_file($dir.'/returns.request')) {
                $proof = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'staff'], $root, $env);
                $proof->setTimeout(120)->mustRun();
                $writeArtifact('before-returns.json', $proof->getOutput());
                $returnsReady = true;
                $writeArtifact('returns.ready', 'verified');
            }
            if ($clarifications !== false && $returnsReady && !$choicesReady && is_file($dir.'/clarifications.request')) {
                $proof = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'returns'], $root, $env);
                $proof->setTimeout(120)->mustRun();
                $writeArtifact('before-clarifications.json', $proof->getOutput());
                (new Process([PHP_BINARY, __DIR__.'/assistant.php', 'homonyms'], $root, $env))->setTimeout(120)->mustRun();
                $choicesReady = true;
                $writeArtifact('clarifications.ready', 'verified');
            }
            if ($lifecycle !== false && $choicesReady) {
                // Freeze the original counts before adding the independent 00024 operation.
                if ($baseline === null && is_file($dir.'/purchase-baseline.request')) {
                    $check = new Process([PHP_BINARY, __DIR__.'/assistant.php', 'clarifications'], $root, $env);
                    $check->setTimeout(120)->mustRun();
                    $baseline = json_decode($check->getOutput(), true, flags: JSON_THROW_ON_ERROR);
                    $writeArtifact('purchase-baseline.ready', 'verified');
                }
                if ($baseline !== null && !$deleted && is_file($dir.'/purchase-delete.request')) {
                    (new Process([PHP_BINARY, __DIR__.'/delete-purchase.php', 'delete'], $root, $env))->setTimeout(120)->mustRun();
                    $deleted = true;
                    $writeArtifact('purchase-delete.ready', 'deleted');
                }
                if ($deleted && !$recovered && is_file($dir.'/purchase-verify.request')) {
                    (new Process([PHP_BINARY, __DIR__.'/delete-purchase.php', 'verify'], $root, $env))->setTimeout(120)->mustRun();
                    $recovered = true;
                    $writeArtifact('purchase-verify.ready', 'verified');
                }
            }
            usleep(100000);
        }
        $test->wait();
        $writeArtifact('assistant-gradle.log', $test->getOutput().$test->getErrorOutput());
        $junit = is_file($report) && !is_link($report) ? simplexml_load_file($report) : false;
        if (!$test->isSuccessful() || !$junit || (int) $junit['tests'] !== 1 || (int) $junit['skipped'] !== 0
            || (int) $junit['errors'] !== 0 || (int) $junit['failures'] !== 0 || !copy($report, $dir.'/assistant-junit.xml')) {
            throw new RuntimeException('Missing fresh passing Assistant scenario.');
        }
        if ($updatePin !== false && !$accepted) {
            throw new RuntimeException('Missing accepted quotation checkpoint.');
        }
        if ($draftPin !== false && !$editing) {
            throw new RuntimeException('Missing updates verification checkpoint.');
        }
        $mode = $editing ? 'edits' : ($accepted ? 'updates' : 'verify');
        if ($optional) {
            if (!$extended) {
                throw new RuntimeException('Missing edits checkpoint.');
            }
            if ($posting && !$posted) {
                throw new RuntimeException('Missing posting checkpoint.');
            }
            $mode = $posting ? 'posting' : 'extensions';
        }
        if ($staffPair) {
            if (!$staffReady) {
                throw new RuntimeException('Missing pre-payroll posting verification.');
            }
            $mode = 'staff';
            if ($returnsPair) {
                if (!$returnsReady) {
                    throw new RuntimeException('Missing returns checkpoint.');
                }
                if ($clarifications !== false && !$choicesReady) {
                    throw new RuntimeException('Missing verified returns before clarifications.');
                }
                $mode = $choicesReady ? 'clarifications' : 'returns';
            }
        }
        if ($lifecycle !== false) {
            if (!$recovered || $mode !== 'clarifications' || !is_array($baseline)) {
                throw new RuntimeException('Missing deleted purchase recovery checkpoint.');
            }
            $mode = 'purchase-recovered';
            $pins['purchase_lifecycle'] = $lifecycle;
            $pins['purchase_draft_verifier'] = hash_file('sha256', __DIR__.'/purchase-draft.php');
            $pins['purchase_helper'] = hash_file('sha256', __DIR__.'/delete-purchase.php');
        }
        $verify = new Process([PHP_BINARY, __DIR__.'/assistant.php', $mode], $root, $env);
        $verify->setTimeout(120)->mustRun();
        $result = json_decode($verify->getOutput(), true, flags: JSON_THROW_ON_ERROR);
        if ($lifecycle !== false && $result !== $baseline + ['additional_deleted_purchase_recovered' => true]) {
            throw new RuntimeException('Purchase recovery changed prior evidence.');
        }
        if (($result['original_receipt'] ?? null) !== true || ($result['healthy_reconciliations'] ?? null) !== 6) {
            throw new RuntimeException('Incomplete Assistant evidence.');
        }
        if ($posting && ($result['verified_approvals'] ?? null) !== ($returnsPair ? 51 : ($staffPair ? 48 : 40))) {
            throw new RuntimeException('Missing posting outcomes.');
        }
        if ($profilePin !== false) {
            if (file_get_contents($dir.'/price-effects') !== json_encode(['unchanged' => true], JSON_THROW_ON_ERROR).PHP_EOL) {
                throw new RuntimeException('Missing or unsafe suggested price read.');
            }
            $result['verified_catalogue_reads'] = 1;
        }
        if ($sharingPin !== false && ($result['sharing_recovered'] ?? null) !== ['not_simulated', 'simulated']) {
            throw new RuntimeException('Missing sharing outcomes.');
        }
        if ($followUp !== false) {
            $effects = file($dir.'/follow-up-effects', FILE_IGNORE_NEW_LINES);
            $expected = array_map(static fn ($follow) => json_encode(['unchanged' => true, 'follow' => $follow],
                JSON_THROW_ON_ERROR), [false, true, false, true]);
            if ($effects !== $expected) {
                throw new RuntimeException('Missing read-only sales follow-up evidence.');
            }
            $result['sales_follow_ups'] = 2;
        }
        $writeArtifact('assistant-proof.json', json_encode($result, JSON_THROW_ON_ERROR));
        $pins['assistant_manifest'] = $manifest;
        if ($extended) {
            foreach ($optional as $name => $hash) {
                $pins['assistant_'.$name] = $hash;
            }
            if (($result['saved_directories'] ?? null) !== 4 || ($result['saved_quotes'] ?? null) !== 6
                || ($result['saved_purchases'] ?? null) !== 1) {
                throw new RuntimeException('Missing extended results.');
            }
        }
        if ($editing) {
            if (($result['saved_catalog'] ?? null) !== 1 || ($result['saved_draft_edits'] ?? null) !== 4
                || ($result['new_draft_sources'] ?? null) !== 2) {
                throw new RuntimeException('Missing paired draft or catalog evidence.');
            }
            $pins['assistant_catalog'] = $catalogPin;
            $pins['assistant_drafts'] = $draftPin;
        }
        if ($updatePin !== false) {
            if (($result['saved_updates'] ?? null) !== 3) {
                throw new RuntimeException('Missing original update results.');
            }
            $pins['assistant_updates'] = $updatePin;
        }
        if ($recordPin !== false) {
            if (($result['saved_records'] ?? null) !== 5) {
                throw new RuntimeException('Five recovered record results required.');
            }
            $pins['assistant_records'] = $recordPin;
        }
        if ($workPin !== false) {
            if (($result['cash_documents'] ?? null) !== 4) {
                throw new RuntimeException('Four recovered cash documents required.');
            }
            $pins['assistant_workflows'] = $workPin;
        }
        if ($profilePin !== false) {
            if (($result['resumed_audio_sale'] ?? null) !== true) {
                throw new RuntimeException('Missing resumed audio proof.');
            }
            $pins['assistant_profiles'] = $profilePin;
        }
    }
    $writeArtifact('source-pins.json', json_encode($pins, JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR));
    $succeeded = true;
} finally {
    if (isset($test) && $test->isRunning()) { $test->stop(2); }
    if ($server !== null) { $server->stop(2); }
    if ($schema !== null) { $schema->drop(); }
    $cleanup = getenv('PAIRED_CLEANUP_PRIVATE');
    if ($cleanup === 'always' || ($succeeded && $cleanup === '1')) {
        foreach (glob($dir.'/*') ?: [] as $artifact) {
            if (is_file($artifact) && !is_link($artifact) && !unlink($artifact)) {
                throw new RuntimeException('Private artifact cleanup failed.');
            }
        }
        if (!rmdir($dir)) {
            throw new RuntimeException('Private directory cleanup failed.');
        }
        fwrite(STDOUT, "Private owned artifacts cleaned.\n");
    } else {
        // Credentials and private logs retained for the owner; no secret contents printed.
        fwrite(STDOUT, 'Private owned artifacts: '.$dir.PHP_EOL);
    }
}
fwrite(STDOUT, "Paired repository smoke and six reconciliations passed.\n");
