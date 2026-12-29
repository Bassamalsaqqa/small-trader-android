<?php

declare(strict_types=1);

use App\Models\{Company, CompanyMobileSetting, CustomerPayment, MobileEventReceipt, Product, SalesInvoice, StockMovement, User};
use App\Services\Accounting\{AccountingReconciliationService, Phase7ReconciliationService};
use App\Services\Inventory\InventoryReconciliationService;
use App\Services\Money\MoneyReconciliationService;
use App\Services\Purchasing\PayablesReconciliationService;
use App\Services\Sales\{CustomerCatalogService, SalesReconciliationService};
use App\Support\Tenancy\CompanyContext;
use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;
use Tests\Support\{AssistantPlatformFixture, AssistantSaleFixture};

if (getenv('PAIRED_ASSISTANT') !== 'synthetic-only' || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing owned Assistant pairing slot.');
}
require __DIR__.'/boot.php';
set_exception_handler(static function (Throwable $error): never {
    fwrite(STDERR, 'Assistant pairing failed ('.get_class($error).").\n");
    exit(1);
});
$dir = getenv('PAIRED_PRIVATE_DIR');
$path = $dir.'/assistant.json';
if ($argv[1] === 'seed') {
    $fixture = new class {
        use AssistantSaleFixture;

        public function actingAs(User $user): void
        {
            auth()->setUser($user);
        }

        public function seed(): array
        {
            $this->assistantSaleFixture();
            AssistantPlatformFixture::enable($this->company);
            $walkIn = app(CustomerCatalogService::class)->save($this->company, $this->owner, [
                'name_ar' => 'نقدي', 'name_en' => 'Walk in', 'default_currency_code' => 'ILS',
                'preferred_locale' => 'en', 'status' => 'active',
            ]);
            CompanyMobileSetting::updateOrCreate(['company_id' => $this->company->id], [
                'walk_in_customer_id' => $walkIn->id, 'default_warehouse_id' => $this->warehouse->id,
                'approved_cash_account_id' => $this->cash->id, 'offline_policy_enabled' => false,
            ]);
            $password = bin2hex(random_bytes(24));
            $this->owner->forceFill(['password' => password_hash($password, PASSWORD_BCRYPT)])->save();

            return ['company' => $this->company->public_id, 'actor' => $this->owner->public_id,
                'email' => $this->owner->email, 'password' => $password, 'instruction' => self::SALE_EN, 'correction' => self::SALE_AR,
                'prior' => $this->priorInvoice->id, 'source' => $this->priorInvoice->public_id,
                'products' => collect($this->products)->pluck('public_id', 'sku')->all()];
        }
    };
    $profiles = [];
    if (getenv('PAIRED_ASSISTANT_PROFILES') !== false) {
        $at = time();
        AssistantPlatformFixture::pairedAudio($at, true);
        file_put_contents($dir.'/audio-at', (string) $at);
        // Synthetic, single-channel AAC. No microphone, provider or external file.
        (new Symfony\Component\Process\Process(['ffmpeg', '-v', 'error', '-nostdin', '-cpucount', '1',
            '-filter_threads', '1', '-f', 'lavfi', '-i', 'sine=d=0.2', '-threads', '1', '-ac', '1',
            '-ar', '16000', '-c:a', 'aac', '-movflags', '+faststart', '-f', 'mp4', $dir.'/audio.mp4']))
            ->setTimeout(15)->mustRun();
        $profiles = ['profiles' => getenv('PAIRED_ASSISTANT_PROFILES')];
    }
    $ordinary = json_decode(file_get_contents($dir.'/handoff.json'), true, flags: JSON_THROW_ON_ERROR);
    $data = $fixture->seed() + $profiles + ['foreign' => $ordinary['foreign_company'], 'expires' => time()+900,
        'android' => getenv('PAIRED_ANDROID_SHA'), 'backend' => getenv('PAIRED_BACKEND_SHA'),
        'manifest' => getenv('PAIRED_ASSISTANT_MANIFEST')];
    file_put_contents($path, json_encode($data, JSON_THROW_ON_ERROR));
    exit;
}
if ($argv[1] !== 'verify') {
    throw new RuntimeException('Unknown fixture command.');
}
$data = json_decode(file_get_contents($path), true, flags: JSON_THROW_ON_ERROR);
$receipt = json_decode(file_get_contents($dir.'/assistant-result.json'), true, flags: JSON_THROW_ON_ERROR);
$company = Company::where('public_id', $data['company'])->sole();
app(CompanyContext::class)->setCompany($company, User::where('public_id', $data['actor'])->sole());
$invoice = SalesInvoice::where('company_id', $company->id)->where('id', '!=', $data['prior'])->sole();
$payment = CustomerPayment::where('company_id', $company->id)->sole();
$allocation = $payment->allocations()->sole();
$event = MobileEventReceipt::where('company_id', $company->id)->sole();
$operation = DB::table('assistant_operations')->where('company_id', $company->id)->sole();
$resumed = isset($data['profiles']);
if ($resumed && ((int) $operation->revision !== 3 || $operation->channel !== 'native'
    || DB::table('assistant_handoffs')->where('operation_ref', $operation->operation_ref)->exists())) {
    throw new RuntimeException('Expected one resumed native operation and no remaining handoff.');
}
if ($invoice->status !== SalesInvoice::STATUS_POSTED || $payment->is_reversed ||
    $invoice->public_id !== $receipt['invoice_id'] || $payment->public_id !== $receipt['payment_id'] ||
    $invoice->invoice_number !== $receipt['invoice_number'] || $payment->payment_number !== $receipt['payment_receipt_number'] ||
    $operation->state !== 'committed' || $operation->client_event_id !== $receipt['client_event_id'] ||
    $event->status !== 'completed' || $event->client_event_id !== $receipt['client_event_id'] ||
    !BigDecimal::of($invoice->grand_total_currency)->isEqualTo('168') || !BigDecimal::of($payment->amount)->isEqualTo('100') ||
    $allocation->sales_invoice_id !== $invoice->id || !BigDecimal::of($allocation->allocated_amount)->isEqualTo('100') ||
    StockMovement::where('company_id', $company->id)->where('movement_type', StockMovement::TYPE_SALE)->count() !== 4) {
    throw new RuntimeException('Original settlement proof mismatch.');
}
$expected = ['ST-301' => ['4', '24.00'], 'ST-302' => ['3', '12.00'], 'ST-303' => ['2', '18.00']];
$lines = $invoice->lines;
if ($lines->count() !== count($expected)) {
    throw new RuntimeException('Expected exactly three posted sale lines.');
}
foreach ($expected as $sku => [$quantity, $price]) {
    $product = Product::where('company_id', $company->id)->where('sku', $sku)->sole();
    $line = $lines->sole('product_id', $product->id);
    $movement = StockMovement::where('company_id', $company->id)->whereKey($line->stock_movement_id)->sole();
    if ($product->public_id !== $data['products'][$sku] || $line->product_sku !== $sku ||
        (int) $line->company_id !== (int) $company->id ||
        !BigDecimal::of($line->quantity)->isEqualTo($quantity) ||
        !BigDecimal::of($line->quantity_base)->isEqualTo($quantity) ||
        !BigDecimal::of($line->unit_price)->isEqualTo($price) ||
        !BigDecimal::of($line->line_total)->isEqualTo(BigDecimal::of($price)->multipliedBy($quantity)) ||
        $movement->movement_type !== StockMovement::TYPE_SALE || $movement->source_type !== 'sales_invoice' ||
        (int) $movement->source_id !== (int) $invoice->id || (int) $movement->product_id !== (int) $product->id ||
        !BigDecimal::of($movement->quantity_delta_base)->isEqualTo('-'.$quantity)) {
        throw new RuntimeException("Incorrect posted sale or stock movement for {$sku}.");
    }
}
foreach ([AccountingReconciliationService::class, SalesReconciliationService::class, MoneyReconciliationService::class,
    Phase7ReconciliationService::class, PayablesReconciliationService::class] as $service) {
    if (!app($service)->reconcile($company)->isHealthy) {
        throw new RuntimeException('Unhealthy reconciliation.');
    }
}
if (!app(InventoryReconciliationService::class)->auditCompany($company)->isHealthy) {
    throw new RuntimeException('Inventory reconciliation failed.');
}
echo json_encode(['original_receipt' => true, 'healthy_reconciliations' => 6, 'resumed_audio_sale' => $resumed], JSON_THROW_ON_ERROR);
