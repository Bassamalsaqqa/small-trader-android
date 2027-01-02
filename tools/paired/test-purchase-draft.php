<?php

declare(strict_types=1);

use Illuminate\Support\Collection;
use Illuminate\Support\Facades\DB;

// Offline only. Load the trusted Account dependencies without booting the app.
if (PHP_SAPI !== 'cli' || $argc !== 2) {
    exit(1);
}
require $argv[1].'/vendor/autoload.php';
require __DIR__.'/purchase-draft.php';

$tables = new class {
    public array $rows;

    public function table(string $name): object
    {
        return new class(collect($this->rows[$name])->map(fn ($row) => (object) $row)) {
            public function __construct(private Collection $rows) {}

            public function where(array|string $field, mixed $value = null): self
            {
                foreach (is_array($field) ? $field : [$field => $value] as $key => $expected) {
                    $this->rows = $this->rows->whereStrict($key, $expected);
                }
                return $this;
            }

            public function sole(): object { return $this->rows->sole(); }
            public function orderBy(string $key): self { return new self($this->rows->sortBy($key)); }
            public function get(): Collection { return $this->rows->values(); }
        };
    }
};
DB::swap($tables);
$scope = ['company_id' => 1];
$review = ['warehouse' => 'W', 'lines' => [['product' => 'A', 'unit' => 'box'], ['product' => 'B', 'unit' => 'book']]];
$fixture = [
    'vendors' => [$scope + ['id' => 2, 'name_en' => 'Paper']],
    'warehouses' => [$scope + ['id' => 3, 'public_id' => 'W', 'is_transit' => false, 'active' => true]],
    'purchases' => [$scope + ['id' => 4, 'public_id' => 'saved', 'vendor_id' => 2, 'warehouse_id' => 3,
        'posting_batch_id' => null, 'purchase_number' => null, 'status' => 'draft', 'currency_code' => 'ILS',
        'grand_total_currency' => '3.0600']],
];
foreach (['test-box', 'test-notebook'] as $i => $code) {
    $fixture['products'][] = $scope + ['id' => 10 + $i, 'sku' => 'ST-'.(301 + $i), 'public_id' => $review['lines'][$i]['product']];
    $fixture['units'][] = $scope + ['id' => 20 + $i, 'public_id' => $review['lines'][$i]['unit'], 'code' => $code];
    $fixture['product_units'][] = $scope + ['id' => 30 + $i, 'product_id' => 10 + $i, 'unit_id' => 20 + $i,
        'is_default_purchase' => true, 'is_default_sale' => false, 'active' => true, 'conversion_to_base' => $i ? '1' : '10'];
    $fixture['purchase_lines'][] = ['id' => 40 + $i, 'purchase_id' => 4, 'product_id' => 10 + $i,
        'product_unit_id' => 30 + $i, 'quantity' => $i ? '1' : '3', 'unit_cost' => $i ? '0.00' : '1.02',
        'unit_conversion_ratio' => $i ? '1' : '10', 'quantity_base' => $i ? '1' : '30', 'stock_movement_id' => null];
}

$cases = [
    ['purchases', 0, 'vendor_id', 9], ['purchases', 0, 'public_id', 'other'], ['purchases', 0, 'currency_code', 'USD'],
    ['purchases', 0, 'grand_total_currency', '3.07'], ['purchases', 0, 'posting_batch_id', 1],
    ['warehouses', 0, 'active', false], ['warehouses', 0, 'is_transit', true], ['warehouses', 0, 'public_id', 'other'],
    ['products', 0, 'public_id', 'B'], ['units', 1, 'public_id', 'box'], ['product_units', 0, 'is_default_sale', true],
    ['product_units', 0, 'conversion_to_base', '1'], ['purchase_lines', 0, 'product_unit_id', 31],
    ['purchase_lines', 1, 'product_id', 10], ['purchase_lines', 1, 'purchase_id', 5],
];
foreach ([0, 1] as $i) {
    foreach (['quantity', 'unit_cost', 'quantity_base', 'unit_conversion_ratio', 'stock_movement_id'] as $field) {
        $cases[] = ['purchase_lines', $i, $field, '99'];
    }
}
$fixture['purchase_lines'][] = ['id' => 42, 'purchase_id' => 5] + $fixture['purchase_lines'][1];
$cases[] = ['purchase_lines', 2, 'purchase_id', 4];
foreach (['00023', '00024'] as $invoice) {
    $fixture['purchases'][0]['vendor_invoice_number'] = $invoice;
    $tables->rows = $fixture;
    if (verifyPurchaseDraft($scope, $invoice, 'saved', $review) !== [40, 41]) {
        throw new RuntimeException('Wrong verified line IDs.');
    }
    foreach ($cases as [$table, $index, $field, $value]) {
        $tables->rows = $fixture;
        $tables->rows[$table][$index][$field] = $value;
        try {
            verifyPurchaseDraft($scope, $invoice, 'saved', $review);
        } catch (RuntimeException $error) {
            continue;
        }
        throw new RuntimeException("Accepted mismatch: $table.$index.$field");
    }
    echo $invoice.' verified, '.count($cases)." mismatches rejected.\n";
}
