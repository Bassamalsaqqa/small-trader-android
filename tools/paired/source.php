<?php

declare(strict_types=1);

/** Fail closed on unavailable Git, resource exhaustion, or unreadable source. */
function pairedGitOutput(string $root, string $arguments): string
{
    $output = [];
    $exitCode = -1;
    exec('git -c core.preloadIndex=false -c core.fsmonitor=false -C '.escapeshellarg($root).' '.$arguments.' 2>/dev/null', $output, $exitCode);
    if ($exitCode !== 0) {
        throw new RuntimeException('Source qualification Git command failed.');
    }
    return trim(implode("\n", $output));
}
