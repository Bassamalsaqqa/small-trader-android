<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

if (!isset($scope, $company, $owner, $dir, $data, $records) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing isolated posting context.');
}
$before = json_decode(file_get_contents($dir.'/before-posting.json'), true, flags: JSON_THROW_ON_ERROR);
$prior = json_decode(file_get_contents($dir.'/extensions-result.json'), true, flags: JSON_THROW_ON_ERROR);
$events = json_decode(file_get_contents($dir.'/posting-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if (($before['saved_purchases'] ?? null) !== 1 || $refs->count() !== 40 || (clone $delivery)->count() !== 40
    || $delivery->distinct()->count('operation_ref') !== 40 || array_column($events, 'action') !== [
        'purchase.edit', 'purchase.receive_unpaid', 'sale.draft', 'sale.post_credit',
        'stock.transfer', 'stock.increase', 'customer.opening', 'vendor.opening',
    ]) {
    throw new RuntimeException('Wrong posting sequence or repeated confirmation.');
}
foreach ($events as $event) {
    $op = DB::table('assistant_operations')->where($scope)->where('operation_ref', $event['operation_ref'])->sole();
    if ($op->state !== 'committed' || $op->channel !== 'native' || $op->actor_id !== $owner->id || (int) $op->revision !== 1
        || $op->action_family !== $event['action'] || $op->client_event_id !== $event['client_event_id']
        || $op->request_key !== $event['request_key'] || $op->review_ref !== $event['review_ref']
        || $op->payload_digest !== $event['payload_digest'] || $op->review_digest !== $event['review_digest']) {
        throw new RuntimeException('Incorrect posting identity.');
    }
}
$standard = ['capabilities 200', 'prepare 200', 'confirm 200', 'status 403', 'status 200'];
foreach (['purchase', 'amendment', 'receiving', 'record', 'posting', 'inventory', 'correction', 'opening'] as $profile) {
    $logs = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
    // Earlier checkpoints already asserted every request preceding this group.
    $logs = array_slice($logs, match ($profile) { 'purchase' => 6, 'record' => 51, default => 0 });
    $expected = match ($profile) {
        'purchase' => ['status 200'],
        'amendment' => ['capabilities 200', 'open 200', ...array_slice($standard, 1), 'open 200'],
        'opening' => [...$standard, ...$standard],
        default => $standard,
    };
    if (count($logs) !== count($expected)) {
        throw new RuntimeException('Unexpected request count for '.$profile);
    }
    foreach ($expected as $i => $request) {
        $effect = json_decode($logs[$i], true, flags: JSON_THROW_ON_ERROR);
        $counts = array_fill(0, $profile === 'purchase' ? 11 : 7, 0);
        if ($profile === 'record' && $request === 'confirm 200') {
            $counts[4] = $counts[6] = 1;
        }
        if (!$effect['unchanged'] || $effect['added'] !== $counts || $effect['request'] !== 'POST '.$request
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Unexpected posting effects for '.$profile.' '.$request);
        }
    }
}
$rows = static fn (string $table) => DB::table($table)->where($scope);
$document = static fn (string $table, string $id) => $rows($table)->where('public_id', $id)->sole();
$record = array_column($events, 'record');
if ($prior[11]['record'] !== $record[0] || $record[0]['id'] !== $record[1]['id'] || $record[2]['id'] !== $record[3]['id']) {
    throw new RuntimeException('Posting created a replacement draft.');
}
$purchase = $document('purchases', $record[1]['id']);
$sale = $document('sales_invoices', $record[3]['id']);
foreach ([[$purchase, 'purchase_number', 1, '4.08'], [$sale, 'invoice_number', 3, '50.00']] as [$doc, $number, $index, $total]) {
    if ($doc->status !== 'posted' || $doc->{$number} !== $record[$index]['number'] || !$doc->posting_batch_id
        || $doc->posted_by !== $owner->id || !BigDecimal::of($doc->grand_total_currency)->isEqualTo($total)
        || $rows('posting_batches')->where('id', $doc->posting_batch_id)->sole()->status !== 'posted') {
        throw new RuntimeException('Wrong posted invoice.');
    }
}
$main = $rows('warehouses')->where('code', $data['warehouse_code'])->sole()->id;
$second = $rows('warehouses')->where('code', 'WH-SECOND')->sole()->id;
$paper = $document('products', $data['products']['ST-301'])->id;
$book = $document('products', $data['products']['ST-302'])->id;
$lines = $rows('purchase_lines')->where('purchase_id', $purchase->id)->orderBy('id')->get();
if ($purchase->vendor_invoice_number !== '00023' || $lines->count() !== 2) {
    throw new RuntimeException('Wrong supplier bill.');
}
$saleLine = $rows('sales_invoice_lines')->where('sales_invoice_id', $sale->id)->sole();
$out = $document('stock_movements', $record[4]['id']);
$in = $document('stock_movements', $record[4]['incoming_id']);
$increase = $document('stock_movements', $record[5]['id']);
if (!$out->inventory_operation_id || $out->inventory_operation_id !== $in->inventory_operation_id
    || !BigDecimal::of($out->value_delta_base)->plus($in->value_delta_base)->isZero()) {
    throw new RuntimeException('Unbalanced transfer.');
}
foreach ([
    [$lines[0]->stock_movement_id, $paper, $main, 'purchase', 40],
    [$lines[1]->stock_movement_id, $book, $main, 'purchase', 1],
    [$saleLine->stock_movement_id, $paper, $main, 'sale', -2],
    [$out->id, $book, $main, 'transfer_out', -2],
    [$in->id, $book, $second, 'transfer_in', 2],
    [$increase->id, $book, $main, 'adjustment_increase', 2],
] as [$id, $product, $warehouse, $type, $delta]) {
    $movement = $rows('stock_movements')->where('id', $id)->sole();
    if ($movement->product_id !== $product || $movement->warehouse_id !== $warehouse || $movement->movement_type !== $type
        || !BigDecimal::of($movement->quantity_delta_base)->isEqualTo($delta)) {
        throw new RuntimeException('Wrong quantity or warehouse for '.$type);
    }
}
foreach ([$main => 48, $second => 2] as $warehouse => $balance) {
    $actual = $rows('inventory_balances')->where('product_id', $book)->where('warehouse_id', $warehouse)->sole();
    if (!BigDecimal::of($actual->quantity_base)->isEqualTo($balance)) {
        throw new RuntimeException('Wrong final notebook balance.');
    }
}
$increaseBatch = $rows('posting_batches')->where('idempotency_key', 'assistant-record:'.$events[5]['request_key'].':gl')->sole();
if ($increaseBatch->source_id !== $increase->id || $increaseBatch->source_type !== $increase->source_type || $increaseBatch->status !== 'posted') {
    throw new RuntimeException('Missing stock correction journal.');
}
$batchIds = [$purchase->posting_batch_id, $sale->posting_batch_id, $increaseBatch->id];
$openingIds = [];
foreach (['customer', 'vendor'] as $i => $side) {
    $item = $document('opening_trade_items', $record[6 + $i]['id']);
    $openingIds[] = $item->id;
    $batchIds[] = $item->posting_batch_id;
    $party = $document($side.'s', $records[$i]['record']['id']);
    if ($item->side !== $side || $item->{$side.'_id'} !== $party->id || $item->original_reference !== '00012'
        || $item->status !== 'posted' || !$item->posting_batch_id || !BigDecimal::of($item->amount_currency)->isEqualTo('14.10')) {
        throw new RuntimeException('Incorrect opening item.');
    }
}
$movementIds = [$lines[0]->stock_movement_id, $lines[1]->stock_movement_id, $saleLine->stock_movement_id,
    $out->id, $in->id, $increase->id];
// The fixture is untaxed. Only the sale also books cost of goods sold.
$saleMovement = $rows('stock_movements')->where('id', $saleLine->stock_movement_id)->sole();
$saleCost = $saleMovement->value_delta_base;
// Account records one allocation even for untracked stock. It must be the sole new allocation.
$allocation = $rows('sales_invoice_lot_allocations')->where('sales_invoice_id', $sale->id)->sole();
if ($allocation->sales_invoice_line_id !== $saleLine->id || $allocation->stock_movement_id !== $saleMovement->id
    || $saleMovement->source_type !== 'sales_invoice' || $saleMovement->source_id !== $sale->id
    || $saleLine->product_id !== $paper || $saleMovement->lot_id !== null || $allocation->inventory_lot_id !== null
    || $allocation->lot_number !== null || $allocation->expiry_date !== null
    || !BigDecimal::of($allocation->quantity_allocated_base)->isEqualTo('2')
    || !BigDecimal::of($saleLine->quantity_base)->isEqualTo('2')
    || !BigDecimal::of($allocation->unit_cost_base)->isEqualTo($saleMovement->unit_cost_base)
    || !BigDecimal::of($allocation->total_cost_base)->isEqualTo($saleLine->cogs_total_base)
    || !BigDecimal::of($allocation->total_cost_base)->plus($saleCost)->isZero()) {
    throw new RuntimeException('Wrong credit sale allocation.');
}
$journals = [['4.08'], ['50.00', BigDecimal::of($saleCost)->negated()], [$increase->value_delta_base], ['14.10'], ['14.10']];
$lineIds = [];
foreach ($batchIds as $index => $batchId) {
    $batch = $rows('posting_batches')->where('id', $batchId)->sole();
    $entries = $rows('posting_lines')->where('posting_batch_id', $batchId)->get();
    if ($batch->status !== 'posted' || $batch->posted_by !== $owner->id || $entries->count() !== 2 * count($journals[$index])) {
        throw new RuntimeException('Wrong journal owner, state or line count.');
    }
    foreach ($journals[$index] as $amount) {
        $value = BigDecimal::of($amount);
        if (!$value->isPositive()) {
            throw new RuntimeException('Expected a nonzero journal amount.');
        }
        foreach ([['debit_base', 'credit_base'], ['credit_base', 'debit_base']] as [$side, $other]) {
            $line = $entries->sole(static fn ($entry) => $value->isEqualTo($entry->{$side}) && BigDecimal::of($entry->{$other})->isZero());
            $lineIds[] = $line->id;
        }
    }
}
$expectedIds = [
    'sales_invoice_lot_allocations' => [$allocation->id],
    'stock_movements' => $movementIds,
    'opening_trade_items' => $openingIds,
    'posting_batches' => $batchIds,
    'posting_lines' => $lineIds,
    'inventory_operations' => $rows('stock_movements')->whereIn('id', $movementIds)
        ->whereNotNull('inventory_operation_id')->distinct()->pluck('inventory_operation_id')->all(),
];
$after = postingEvidenceSnapshot();
foreach ($expectedIds as $table => $expected) {
    $old = $before['checkpoint'][$table] ?? throw new RuntimeException('Missing posting baseline.');
    $added = array_keys(array_diff_key($after[$table], $old));
    sort($added, SORT_NUMERIC);
    sort($expected, SORT_NUMERIC);
    if ($added !== $expected || array_diff_assoc($old, $after[$table])) {
        throw new RuntimeException('Additional, missing or altered posting evidence in '.$table);
    }
}
unset($before['checkpoint']);
if (isset($data['staff'])) {
    $before['staff_baseline'] = staffSnapshot();
}
checkAssistantReconciliations($company);
echo json_encode($before + ['verified_approvals' => 40, 'posted_invoices' => 2, 'verified_movements' => 6,
    'posted_openings' => 2], JSON_THROW_ON_ERROR);
