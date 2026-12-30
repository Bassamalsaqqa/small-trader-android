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
$vendor = DB::table('vendors')->where($scope)->where('name_en', 'Paper')->sole();
$draft = DB::table('purchases')->where($scope)->where('vendor_id', $vendor->id)->where('vendor_invoice_number', '00023')->sole();
$lines = DB::table('purchase_lines')->where('purchase_id', $draft->id)->orderBy('id')->get();
if ($results[11]['record']['id'] !== $draft->public_id || $results[11]['record']['number'] !== null
    || $draft->purchase_number !== null || $draft->status !== 'draft' || $draft->currency_code !== 'ILS'
    || !BigDecimal::of($draft->grand_total_currency)->isEqualTo('3.06') || $lines->count() !== 2
    || !BigDecimal::of($lines[0]->quantity)->isEqualTo(3) || !BigDecimal::of($lines[0]->unit_cost)->isEqualTo('1.02')
    || !BigDecimal::of($lines[1]->quantity)->isEqualTo(1) || !BigDecimal::of($lines[1]->unit_cost)->isZero()
    || $lines[0]->stock_movement_id !== null || $lines[1]->stock_movement_id !== null) {
    throw new RuntimeException('Unexpected purchase draft or stock effects.');
}
$reviewed = json_decode(file_get_contents($dir.'/purchase-selection.json'), true, flags: JSON_THROW_ON_ERROR);
$receiving = DB::table('warehouses')->where($scope)->where('id', $draft->warehouse_id)->sole();
if ($receiving->public_id !== $reviewed['warehouse'] || $receiving->is_transit || !$receiving->active
    || count($reviewed['lines']) !== 2) {
    throw new RuntimeException('Wrong receiving warehouse or selections.');
}
foreach (['ST-301', 'ST-302'] as $i => $sku) {
    $product = DB::table('products')->where($scope)->where('sku', $sku)->sole();
    $mapping = DB::table('product_units')->where($scope)->where('product_id', $product->id)
        ->where('is_default_purchase', true)->sole();
    $unit = DB::table('units')->where($scope)->where('id', $mapping->unit_id)->sole();
    if ($product->public_id !== $reviewed['lines'][$i]['product'] || $unit->public_id !== $reviewed['lines'][$i]['unit']
        || $unit->code !== ($i === 0 ? 'test-box' : 'test-notebook') || ($i === 0 && $mapping->is_default_sale)
        || $lines[$i]->product_id !== $product->id || $lines[$i]->product_unit_id !== $mapping->id
        || !BigDecimal::of($lines[$i]->unit_conversion_ratio)->isEqualTo($i === 0 ? 10 : 1)
        || !BigDecimal::of($lines[$i]->quantity_base)->isEqualTo($i === 0 ? 30 : 1)) {
        throw new RuntimeException('Wrong purchase product, default mapping or base quantity.');
    }
}
checkAssistantReconciliations($company);
if (isset($data['posting'])) {
    $before['checkpoint'] = postingEvidenceSnapshot();
}
echo json_encode($before + ['saved_directories' => 4, 'saved_quotes' => 6, 'saved_purchases' => 1], JSON_THROW_ON_ERROR);
