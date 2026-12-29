using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;

namespace PhoneSpeaker;

internal static class WifiTransport
{
    internal const int AudioPort = 45879;
    private const int DiscoveryPort = 45880;
    private const string DiscoveryRequest = "PHONE_SPEAKER_DISCOVER_1";
    private const string DiscoveryResponse = "PHONE_SPEAKER_HERE_1 ";

    internal static async Task<IReadOnlyList<string>> DiscoverAsync(CancellationToken token)
    {
        using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        var targets = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up) continue;
            foreach (var address in adapter.GetIPProperties().UnicastAddresses)
            {
                if (address.Address.AddressFamily != AddressFamily.InterNetwork || address.IPv4Mask == null) continue;
                byte[] ip = address.Address.GetAddressBytes();
                byte[] mask = address.IPv4Mask.GetAddressBytes();
                var broadcast = new byte[4];
                for (int i = 0; i < broadcast.Length; i++)
                    broadcast[i] = (byte)(ip[i] | ~mask[i]);
                targets.Add(new IPAddress(broadcast));
            }
        }

        byte[] request = Encoding.ASCII.GetBytes(DiscoveryRequest);
        foreach (var target in targets)
        {
            try { await udp.SendAsync(request, new IPEndPoint(target, DiscoveryPort), token); }
            catch (SocketException) { }
        }

        var found = new HashSet<string>();
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(2));
        try
        {
            while (true)
            {
                var response = await udp.ReceiveAsync(timeout.Token);
                if (Encoding.UTF8.GetString(response.Buffer).StartsWith(DiscoveryResponse, StringComparison.Ordinal))
                    found.Add(response.RemoteEndPoint.Address.ToString());
            }
        }
        catch (OperationCanceledException) when (!token.IsCancellationRequested) { }
        return found.Order().ToList();
    }

    internal static async Task<TcpClient> ConnectAsync(string address, string code, CancellationToken token)
    {
        if (!IPAddress.TryParse(address, out var ip) || ip.AddressFamily != AddressFamily.InterNetwork)
            throw new ArgumentException("Enter the phone's IPv4 address.");
        if (code.Length != 6 || code.Any(c => c < '0' || c > '9'))
            throw new ArgumentException("Enter the six-digit pairing code shown on the phone.");

        var client = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        try
        {
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
            timeout.CancelAfter(TimeSpan.FromSeconds(8));
            await client.ConnectAsync(ip, AudioPort, timeout.Token);
            var stream = client.GetStream();
            await stream.WriteAsync(Encoding.ASCII.GetBytes("PSP2" + code), timeout.Token);
            var response = new byte[1];
            await stream.ReadExactlyAsync(response, timeout.Token);
            if (response[0] != 1) throw new IOException("Incorrect pairing code.");
            return client;
        }
        catch (OperationCanceledException) when (!token.IsCancellationRequested)
        {
            client.Dispose();
            throw new IOException("The phone did not respond. Check its Wi-Fi receiver and IP address.");
        }
        catch
        {
            client.Dispose();
            throw;
        }
    }
}
