import React, { useState } from 'react';
import axios from 'axios';
import './Login.css';

const API_URL = 'http://localhost:4000';

// onLoginSuccess: Başarılı giriş yapıldığında App.js'e haber veren fonksiyon
function Login({ onLoginSuccess }) {
    // 'login' veya 'register' modları arasında geçiş yapmak için state
    const [mode, setMode] = useState('login'); 
    
    // Form alanları için state'ler
    const [username, setUsername] = useState('');
    const [password, setPassword] = useState('');
    const [error, setError] = useState('');

    const handleLogin = async (e) => {
        e.preventDefault();
        setError('');
        try {
            const response = await axios.post(`${API_URL}/api/login`, { username, password });
            // Gelen token ve kullanıcı bilgilerini App.js'e iletiyoruz.
            onLoginSuccess(response.data); 
        } catch (err) {
            setError('Kullanıcı adı veya şifre hatalı!');
        }
    };

    const handleRegister = async (e) => {
    e.preventDefault();
    setError('');

    // Şifrenin çok kısa olmasını engellemek için basit bir kontrol
    if (password.length < 6) {
        setError('Şifre en az 6 karakter olmalıdır.');
        return;
    }

    try {
        // Yorum satırlarını kaldırdık ve kodu aktif ettik.
        // Bu kod, backend'e /api/register adresine bir POST isteği gönderecek.
        const response = await axios.post(`${API_URL}/api/register`, { username, password });
        
        // Backend'den gelen başarılı mesajını gösteriyoruz.
        alert(response.data.message); 
        
        // Kullanıcıyı bilgilendirip login ekranına yönlendiriyoruz.
        setMode('login'); 
        setError(''); // Hata mesajını temizle
        setUsername(''); // Inputları temizle
        setPassword(''); // Inputları temizle

    } catch (err) {
        // Backend'den bir hata dönerse (örn: kullanıcı adı alınmış) onu göster.
        if (err.response && err.response.data && err.response.data.message) {
            setError(err.response.data.message);
        } else {
            setError('Kayıt sırasında bir hata oluştu. Lütfen tekrar deneyin.');
        }
    }
};

    return (
        <div className="login-container">
            <div className="login-box">
                {mode === 'login' ? (
                    <>
                        <h1>Giriş Yap</h1>
                        <p>Ponpon arşivine erişmek için giriş yapın.</p>
                        <form onSubmit={handleLogin} className="login-form">
                            <input
                                type="text"
                                placeholder="Kullanıcı Adı"
                                value={username}
                                onChange={(e) => setUsername(e.target.value)}
                                required
                            />
                            <input
                                type="password"
                                placeholder="Şifre"
                                value={password}
                                onChange={(e) => setPassword(e.target.value)}
                                required
                            />
                            <button type="submit">Giriş Yap</button>
                            {error && <p className="login-error">{error}</p>}
                        </form>
                        <button className="toggle-button" onClick={() => setMode('register')}>
                            Hesabınız yok mu? Yeni Kullanıcı Ekle
                        </button>
                    </>
                ) : (
                    <>
                        <h1>Yeni Kullanıcı Ekle</h1>
                        <p>Yeni bir hesap oluşturun.</p>
                        <form onSubmit={handleRegister} className="login-form">
                            <input
                                type="text"
                                placeholder="Kullanıcı Adı"
                                value={username}
                                onChange={(e) => setUsername(e.target.value)}
                                required
                            />
                            <input
                                type="password"
                                placeholder="Şifre"
                                value={password}
                                onChange={(e) => setPassword(e.target.value)}
                                required
                            />
                            <button type="submit">Kullanıcı Oluştur</button>
                            {error && <p className="login-error">{error}</p>}
                        </form>
                        <button className="toggle-button" onClick={() => setMode('login')}>
                            Zaten bir hesabınız var mı? Giriş Yap
                        </button>
                    </>
                )}
            </div>
        </div>
    );
}

export default Login;