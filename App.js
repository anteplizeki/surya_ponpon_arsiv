import React, { useState, useEffect } from 'react';
import axios from 'axios';
import Login from './Login';
import PonponArsivi from './PonponArsivi';
import './App.css'; // Ana stiller burada kalabilir

function App() {
    const [user, setUser] = useState(null); // {username, role, token}

    // Uygulama ilk açıldığında localStorage'ı kontrol et
    useEffect(() => {
        const token = localStorage.getItem('surya_token');
        const userData = localStorage.getItem('surya_user');

        if (token && userData) {
            const parsedUser = JSON.parse(userData);
            handleLoginSuccess({ token, user: parsedUser });
        }
    }, []);


    const handleLoginSuccess = ({ token, user: userData }) => {
        // Gelen bilgileri sakla
        localStorage.setItem('surya_token', token);
        localStorage.setItem('surya_user', JSON.stringify(userData));
        
        // Axios'a her istek için token'ı eklemesini söyle
        axios.defaults.headers.common['Authorization'] = `Bearer ${token}`;
        
        setUser({ ...userData, token });
    };

    const handleLogout = () => {
        // Saklanan tüm bilgileri temizle
        localStorage.removeItem('surya_token');
        localStorage.removeItem('surya_user');
        delete axios.defaults.headers.common['Authorization'];
        setUser(null);
    };

    // Eğer kullanıcı bilgisi (user state'i) yoksa Login sayfasını göster,
    // varsa PonponArsivi sayfasını göster.
    return (
        <div>
            {user ? (
                <PonponArsivi user={user} onLogout={handleLogout} />
            ) : (
                <Login onLoginSuccess={handleLoginSuccess} />
            )}
        </div>
    );
}

export default App;