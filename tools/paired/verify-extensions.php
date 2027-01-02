<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

if (!isset($scope, $company, $owner, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing extended verification context.');
}
$before = json_decode(file_get_contents($dir.'/before-extensions.json'), true, flags: JSON_THROW_ON_ERROR);
$edits = json_decode(file_get_contents($dir.'/edits-result.json'), true, flags: JSON_THROW_ON_ERROR);
$results = json_decode(file_get_contents($dir.'/extensions-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if (($before['saved_draft_edits'] ?? null) !== 4 || $refs->count() !== 32 || (clone $delivery)->count() !== 32
    || $delivery->distinct()->count('operation_ref') !== 32 || array_column($results, 'action') !== [
        'unit.create', 'unit.edit', 'warehouse.create', 'warehouse.edit', 'quotation.draft',
        'quotation.mark_sent', 'quotation.reopen', 'quotation.mark_sent', 'quotation.accept',
        'quotation.mark_sent', 'quotation.reject', 'purchase.draft',
    ]) {
    throw new RuntimeException('Missing or repeated results.');
}
$logs = [];
foreach (['directory', 'quote', 'purchase', 'record'] as $profile) {
    $logs[$profile] = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
}
// Prior checkpoints verified 34 record requests and two sets of six draft creation and lookup requests.
$logs['record'] = array_slice($logs['record'], 46);
foreach ($results as $i => $result) {
    $profile = match (true) {
        $i < 4 => 'directory', $i === 4 => 'record', $i === 11 => 'purchase', default => 'quote',
    };
    $revised = in_array($i, [1, 3, 11], true);
    $row = DB::table('assistant_operations')->where($scope)->where('operation_ref', $result['operation_ref'])->sole();
    if ($row->action_family !== $result['action'] || $row->state !== 'committed' || (int) $row->revision !== ($revised ? 2 : 1)
        || $row->channel !== 'native' || (int) $row->actor_id !== (int) $owner->id
        || $row->client_event_id !== $result['client_event_id'] || $row->request_key !== $result['request_key']
        || $row->review_ref !== $result['review_ref'] || $row->payload_digest !== $result['payload_digest']
        || $row->review_digest !== $result['review_digest']) {
        throw new RuntimeException('Unexpected operation identity.');
    }
    $requests = ['capabilities 200', 'prepare 200'];
    if ($revised) {
        $requests[] = 'revise 200';
    }
    foreach ([...$requests, 'confirm 200', 'status 403', 'status 200'] as $request) {
        $effect = json_decode(array_shift($logs[$profile]) ?? '', true, flags: JSON_THROW_ON_ERROR);
        $added = array_fill(0, $profile === 'record' ? 7 : 11, 0);
        if ($request === 'confirm 200') {
            foreach (match ($i) { 0 => [7 => 1], 2 => [8 => 1], 4 => [3 => 1, 5 => 1], 11 => [9 => 1, 10 => 2], default => [] } as $key => $count) {
                $added[$key] = $count;
            }
        }
        if ($effect['request'] !== 'POST '.$request || !$effect['unchanged'] || $effect['added'] !== $added
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Unexpected extended effects.');
        }
    }
}
if (array_filter($logs)) {
    throw new RuntimeException('Extra extended requests.');
}
foreach ([0 => 'units', 2 => 'warehouses'] as $i => $table) {
    $record = $results[$i]['record'];
    $entry = DB::table($table)->where($scope)->where('public_id', $record['id'])->sole();
    if ($results[$i + 1]['record'] !== $record || $entry->name_ar !== 'سجل تجريبي' || $entry->name_en !== 'Revised'
        || $entry->code !== $record['number'] || $entry->code !== ($i === 0 ? '0015' : '0016')
        || ($i === 0 && (!$entry->allows_fraction || (int) $entry->decimal_places !== 4))
        || ($i === 2 && ($entry->is_default || $entry->is_transit))) {
        throw new RuntimeException('Unexpected directory details.');
    }
}
foreach ([[5, 8, $edits[6]['record'], 'accepted'], [9, 10, $results[4]['record'], 'rejected']] as [$start, $end, $record, $status]) {
    $quote = DB::table('quotations')->where($scope)->where('public_id', $record['id'])->sole();
    if ($quote->status !== $status || $quote->quotation_number !== $record['number'] || $quote->converted_to_invoice_id !== null
        || !BigDecimal::of($quote->grand_total_currency)->isEqualTo(50)) {
        throw new RuntimeException('Unexpected quotation state.');
    }
    for ($i = $start; $i <= $end; ++$i) {
        if ($results[$i]['record'] !== $record) {
            throw new RuntimeException('Unexpected quotation target.');
        }
    }
}
require_once __DIR__.'/purchase-draft.php';
if ($results[11]['record']['number'] !== null) {
    throw new RuntimeException('Unexpected purchase number.');
}
$reviewed = json_decode(file_get_contents($dir.'/purchase-selection.json'), true, flags: JSON_THROW_ON_ERROR);
verifyPurchaseDraft($scope, '00023', $results[11]['record']['id'], $reviewed);
checkAssistantReconciliations($company);
if (isset($data['posting'])) {
    $before['checkpoint'] = postingEvidenceSnapshot();
}
echo json_encode($before + ['saved_directories' => 4, 'saved_quotes' => 6, 'saved_purchases' => 1], JSON_THROW_ON_ERROR);
