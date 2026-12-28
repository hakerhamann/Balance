param([switch]$Check)
$ErrorActionPreference='Stop'
function Invoke-BalancePhone([ValidateSet('status','release','transfer')]$Action,[ValidateSet('wife','husband')]$Role,[string]$Lease='') {
    if ($Action -eq 'release' -and $Lease -notmatch '^[a-f0-9]{32}$') {throw 'lease'}
    if ($Action -eq 'transfer' -and $Lease -cnotmatch '^[a-f0-9]{16}$'){throw 'code'}
    $lines=Get-Content "$HOME/Desktop/Доступ к VPS.txt" -Encoding UTF8
    $address=$lines[0].Trim()
    if ($address -notmatch '^[0-9.]+$' -or $lines[1].Trim() -ne 'root'){throw 'address'}
    $env:SSH_ASKPASS_REQUIRE='force'
    $env:SSH_ASKPASS="$PSScriptRoot\AskBalance.cmd"
    $env:DISPLAY=':0'
    $response="$Action $Role $Lease" | & "$env:SystemRoot\System32\OpenSSH\ssh.exe" -T -o StrictHostKeyChecking=yes -o NumberOfPasswordPrompts=1 -o ConnectTimeout=10 "root@$address" 'cd /opt/balance-https && PYTHONPATH=/opt/balance-https/libs141 python3 -B -c ''import devices,sys,json; a,*args=sys.stdin.readline().split(); print(json.dumps(devices.transfer(*args) if a=="transfer" else devices.control(a,*args)))''' 2>&1
    if($LASTEXITCODE){throw 'ssh'}
    return ("$response" | ConvertFrom-Json)
}
Add-Type -AssemblyName PresentationFramework
[xml]$layout=@"
<Window xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation" Title="Баланс · Телефоны" Width="470" SizeToContent="Height" WindowStartupLocation="CenterScreen" ResizeMode="NoResize" FontSize="16" Background="#F4F7FB">
<StackPanel Margin="26">
<TextBlock Text="Доступ к семейной книге" FontWeight="SemiBold" FontSize="23" Margin="0,0,0,16"/>
<ComboBox Name="Role" Padding="8" SelectedIndex="0"><ComboBoxItem>Жена</ComboBoxItem><ComboBoxItem>Муж</ComboBoxItem></ComboBox>
<TextBlock Name="Info" TextWrapping="Wrap" Margin="0,12" Foreground="#155760"/>
<TextBox Name="Prefix" MaxLength="16" Padding="6" ToolTip="Идентификатор переноса из нового приложения"/>
<Button Name="Transfer" Content="Перенести роль с версии 1.3.1" Padding="8" Margin="0,6"/>
<Button Name="Release" Content="Отвязать телефон" Padding="8" Margin="0,10" Foreground="#9C2626"/>
<Button Name="Refresh" Content="Обновить статус" Padding="6"/>
</StackPanel></Window>
"@
$window=[Windows.Markup.XamlReader]::Load([Xml.XmlNodeReader]::new($layout))
foreach($id in 'Role','Info','Prefix','Transfer','Release','Refresh'){
    $element=$window.FindName($id)
    if(!$element){throw 'layout'}
    Set-Variable -Name "ui$id" -Value $element
}
if($Check){return}
function Format-BalanceDate($seconds) {
    if(!$seconds){return 'нет сведений'}
    return [DateTimeOffset]::FromUnixTimeSeconds([long]$seconds).ToLocalTime().ToString('dd.MM.yyyy HH:mm')
}
function Update-BalancePhone($action) {
    $role=@('wife','husband')[$uiRole.SelectedIndex]
    $label=$uiRole.SelectedItem.Content
    if($action -eq 'release'){
        $warning="Отвязать телефон «$label»? Состояние очереди неизвестно. По возможности дождитесь синхронизации и проверьте, что очередь пуста. Неотправленные изменения останутся только на старом телефоне. Без сети он сохранит доступ к копии до проверки связи. Книга на сервере сохранится."
        if([Windows.MessageBox]::Show($warning,'Баланс','YesNo','Warning','No') -ne 'Yes'){return}
    }
    $uiRelease.IsEnabled=$false
    try {
        if($action -eq 'release'){$null=Invoke-BalancePhone release $role $uiRelease.Tag}
        $uiRelease.Tag=$null
        $result=Invoke-BalancePhone status $role
        if($null -eq $result -or ($result.PSObject.Properties.Name -and !$result.lease)){throw 'status'}
        if(!$result.lease){$uiInfo.Text='Свободна';return}
        if($result.lease -cnotmatch '^[a-f0-9]{32}$'){throw 'lease'}
        $model=if($result.model){$result.model}else{'нет сведений'}
        $uiInfo.Text="Занята`nМодель · $model`nПривязка · $(Format-BalanceDate $result.bound)`nПоследняя активность · $(Format-BalanceDate $result.seen)"
        $uiRelease.Tag=$result.lease
        $uiRelease.IsEnabled=$true
    } catch {$uiInfo.Text='Не удалось проверить сервер или статус изменился. Обновите статус. При смене ключа SSH остановитесь.'}
}
$uiRole.Add_SelectionChanged({Update-BalancePhone status})
$uiRefresh.Add_Click({Update-BalancePhone status})
$uiTransfer.Add_Click({
    $value=$uiPrefix.Text.Trim().ToLowerInvariant()
    if($value -notmatch '^[a-f0-9]{16}$'){$uiInfo.Text='Введите 16 символов со своего нового телефона.';return}
    if([Windows.MessageBox]::Show("Старая книга синхронизирована? Перенести роль на телефон, показывающий $value?",'Баланс','YesNo','Warning','No') -ne 'Yes'){return}
    try {
        $null=Invoke-BalancePhone transfer (@('wife','husband')[$uiRole.SelectedIndex]) $value
        $uiPrefix.Clear()
        Update-BalancePhone status
        $uiInfo.Text='Перенос подтверждён. Снова нажмите роль на телефоне.'
    } catch {$uiInfo.Text='Проверьте роль и идентификатор. Повторите запрос на телефоне.'}
})
$uiRelease.Add_Click({Update-BalancePhone release})
$window.Add_ContentRendered({Update-BalancePhone status})
$null=$window.ShowDialog()
