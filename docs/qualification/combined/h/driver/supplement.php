<?php
declare(strict_types=1);
use Symfony\Component\Process\Process;
if (!$choicesReady || !is_file($dir.'/assistant-proof.json')) throw new RuntimeException('Incomplete earlier checks');
$class='com.example.data.mobile.assistant.PairedReselectTest';
$report=$android.'/app/build/test-results/testDebugUnitTest/TEST-'.$class.'.xml';
if (is_file($report) && !unlink($report)) throw new RuntimeException('Stale supplemental XML');
$gradleCommand[array_key_last($gradleCommand)]=$class;
$test=new Process($gradleCommand,$android,$gradleEnv);
$test->setTimeout(600)->start();
$steps=[];
foreach (['sku-fresh','sku-saved','barcode-fresh','barcode-saved'] as $case) {
    $steps[]=$case.'-start';
    $steps[]=$case.'-end';
}
$evidence=[];
while ($test->isRunning()) {
    $test->checkTimeout();
    if ($steps && is_file($dir.'/'.$steps[0].'.request')) {
        $step=array_shift($steps);
        $verify=new Process([PHP_BINARY,__DIR__.'/assistant.php','reselect',$step],$root,$env);
        $verify->setTimeout(100)->run();
        if (!$verify->isSuccessful()) {
            $writeArtifact('checkpoint-error.log',$verify->getErrorOutput());
            throw new RuntimeException("Failed supplemental checkpoint $step");
        }
        $body=$verify->getOutput();
        $out=json_decode($body,true,flags:JSON_THROW_ON_ERROR);
        if (str_ends_with($step,'-end')) $evidence[]=$out;
        $writeArtifact('answer.tmp',$body);
        if (!rename($dir.'/answer.tmp',$dir.'/'.$step.'.done')) throw new RuntimeException('Checkpoint output');
    }
    usleep(100000);
}
$test->wait();
$writeArtifact('reselect-gradle.log',$test->getOutput().$test->getErrorOutput());
$junit=is_file($report)&&!is_link($report)?simplexml_load_file($report):false;
if (!$test->isSuccessful() || !$junit || (int)$junit['tests']!==1 || (int)$junit['skipped'] || (int)$junit['errors'] || (int)$junit['failures']
    || $steps || count($evidence)!==4 || !copy($report,$dir.'/reselect-junit.xml')) throw new RuntimeException('Incomplete reselection evidence');
$writeArtifact('reselect-proof.json',json_encode($evidence,JSON_THROW_ON_ERROR));
